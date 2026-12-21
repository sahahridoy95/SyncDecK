package core

import (
	"bufio"
	"crypto/subtle"
	"fmt"
	"io"
	"net"
	"os"
	"path"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"
)

// A small FTP server (passive mode) so any FTP app, player or file manager can open the shared folders.
type ftpServer struct {
	ln    net.Listener
	v     vfs
	user  string
	pass  string
	write func() bool
	mu    sync.Mutex
	conns map[net.Conn]bool
}

func newFTP(v vfs, user, pass string, write func() bool) (*ftpServer, int, error) {
	var ln net.Listener
	var err error
	for _, p := range []int{21, 2121} {
		ln, err = net.Listen("tcp", fmt.Sprintf(":%d", p))
		if err == nil {
			break
		}
	}
	if err != nil {
		return nil, 0, err
	}
	f := &ftpServer{ln: ln, v: v, user: user, pass: pass, write: write, conns: map[net.Conn]bool{}}
	go f.serve()
	return f, ln.Addr().(*net.TCPAddr).Port, nil
}

func (f *ftpServer) stop() {
	f.ln.Close()
	f.mu.Lock()
	for c := range f.conns {
		c.Close()
	}
	f.mu.Unlock()
}

func (f *ftpServer) serve() {
	for {
		c, err := f.ln.Accept()
		if err != nil {
			return
		}
		f.mu.Lock()
		f.conns[c] = true
		f.mu.Unlock()
		go func() {
			defer func() {
				c.Close()
				f.mu.Lock()
				delete(f.conns, c)
				f.mu.Unlock()
			}()
			f.handle(c)
		}()
	}
}

type ftpSess struct {
	c      net.Conn
	f      *ftpServer
	cwd    string
	user   string
	authed bool
	pasv   net.Listener
	rnfr   string
	rest   int64
}

func (s *ftpSess) say(code int, msg string) { fmt.Fprintf(s.c, "%d %s\r\n", code, msg) }

func (s *ftpSess) abs(arg string) string {
	if strings.HasPrefix(arg, "/") {
		return path.Clean(arg)
	}
	return path.Clean(path.Join(s.cwd, arg))
}

func (f *ftpServer) handle(c net.Conn) {
	s := &ftpSess{c: c, f: f, cwd: "/"}
	s.say(220, "SyncDecK FTP ready")
	rd := bufio.NewReader(c)
	for {
		_ = c.SetReadDeadline(time.Now().Add(10 * time.Minute))
		line, err := rd.ReadString('\n')
		if err != nil {
			return
		}
		line = strings.TrimRight(line, "\r\n")
		cmd, arg := line, ""
		if i := strings.IndexByte(line, ' '); i >= 0 {
			cmd, arg = line[:i], strings.TrimSpace(line[i+1:])
		}
		cmd = strings.ToUpper(cmd)
		if !s.dispatch(cmd, arg) {
			return
		}
	}
}

func (s *ftpSess) dispatch(cmd, arg string) bool {
	switch cmd {
	case "USER":
		s.user = arg
		s.say(331, "Password please")
		return true
	case "PASS":
		ip := hostOf(s.c.RemoteAddr().String())
		if loginGuard.Blocked(ip) {
			s.say(530, "Too many wrong passwords. Try again later")
			return false
		}
		okU := subtle.ConstantTimeCompare([]byte(s.user), []byte(s.f.user)) == 1
		okP := subtle.ConstantTimeCompare([]byte(arg), []byte(s.f.pass)) == 1
		if okU && okP {
			s.authed = true
			s.say(230, "Welcome")
		} else {
			loginGuard.Fail(ip)
			time.Sleep(time.Second)
			s.say(530, "Wrong user or password")
		}
		return true
	case "QUIT":
		s.say(221, "Bye")
		return false
	case "NOOP":
		s.say(200, "OK")
		return true
	case "SYST":
		s.say(215, "UNIX Type: L8")
		return true
	case "FEAT":
		fmt.Fprint(s.c, "211-Features\r\n UTF8\r\n SIZE\r\n MDTM\r\n REST STREAM\r\n EPSV\r\n211 End\r\n")
		return true
	case "OPTS":
		s.say(200, "OK")
		return true
	case "AUTH":
		s.say(534, "No TLS")
		return true
	}
	if !s.authed {
		s.say(530, "Log in first")
		return true
	}
	switch cmd {
	case "PWD", "XPWD":
		s.say(257, fmt.Sprintf("%q is the current folder", s.cwd))
	case "CWD", "XCWD":
		p := s.abs(arg)
		if real, top, err := s.f.v.resolve(p); err == nil && (top || isDir(real)) {
			s.cwd = p
			s.say(250, "OK")
		} else {
			s.say(550, "No such folder")
		}
	case "CDUP", "XCUP":
		s.cwd = path.Dir(s.cwd)
		s.say(250, "OK")
	case "TYPE":
		s.say(200, "OK")
	case "MODE", "STRU":
		s.say(200, "OK")
	case "PASV":
		s.openPasv(false)
	case "EPSV":
		s.openPasv(true)
	case "PORT", "EPRT":
		s.say(502, "Use passive mode")
	case "LIST", "NLST", "MLSD":
		s.list(cmd, arg)
	case "RETR":
		s.retr(arg)
	case "STOR", "APPE":
		s.stor(arg, cmd == "APPE")
	case "REST":
		n, _ := strconv.ParseInt(arg, 10, 64)
		s.rest = n
		s.say(350, "OK")
	case "SIZE":
		if real, top, err := s.f.v.resolve(s.abs(arg)); err == nil && !top {
			if st, err := os.Stat(real); err == nil && !st.IsDir() {
				s.say(213, strconv.FormatInt(st.Size(), 10))
				break
			}
		}
		s.say(550, "No such file")
	case "MDTM":
		if real, top, err := s.f.v.resolve(s.abs(arg)); err == nil && !top {
			if st, err := os.Stat(real); err == nil {
				s.say(213, st.ModTime().UTC().Format("20060102150405"))
				break
			}
		}
		s.say(550, "No such file")
	case "DELE", "RMD", "XRMD", "MKD", "XMKD", "RNFR", "RNTO":
		s.change(cmd, arg)
	default:
		s.say(502, "Not supported")
	}
	return true
}

func isDir(p string) bool { st, err := os.Stat(p); return err == nil && st.IsDir() }

func (s *ftpSess) openPasv(ext bool) {
	if s.pasv != nil {
		s.pasv.Close()
	}
	ln, err := net.Listen("tcp4", ":0")
	if err != nil {
		s.say(425, "Cannot open a data port")
		return
	}
	s.pasv = ln
	port := ln.Addr().(*net.TCPAddr).Port
	if ext {
		s.say(229, fmt.Sprintf("Entering Extended Passive Mode (|||%d|)", port))
		return
	}
	ip := net.IPv4(127, 0, 0, 1)
	if a, ok := s.c.LocalAddr().(*net.TCPAddr); ok && a.IP.To4() != nil {
		ip = a.IP.To4()
	}
	s.say(227, fmt.Sprintf("Entering Passive Mode (%d,%d,%d,%d,%d,%d)", ip[0], ip[1], ip[2], ip[3], port>>8, port&255))
}

func (s *ftpSess) data() net.Conn {
	if s.pasv == nil {
		s.say(425, "Use PASV first")
		return nil
	}
	ln := s.pasv
	s.pasv = nil
	defer ln.Close()
	if t, ok := ln.(*net.TCPListener); ok {
		_ = t.SetDeadline(time.Now().Add(15 * time.Second))
	}
	c, err := ln.Accept()
	if err != nil {
		s.say(425, "Data connection failed")
		return nil
	}
	return c
}

type ftpEntry struct {
	name string
	dir  bool
	size int64
	mod  time.Time
}

func (s *ftpSess) entries(p string) ([]ftpEntry, bool) {
	real, top, err := s.f.v.resolve(p)
	if err != nil {
		return nil, false
	}
	var out []ftpEntry
	if top {
		for _, r := range s.f.v.roots() {
			out = append(out, ftpEntry{r.Name, true, 0, time.Now()})
		}
		return out, true
	}
	ds, err := os.ReadDir(real)
	if err != nil {
		return nil, false
	}
	for _, d := range ds {
		st, err := d.Info()
		if err != nil {
			continue
		}
		out = append(out, ftpEntry{d.Name(), d.IsDir(), st.Size(), st.ModTime()})
	}
	sort.Slice(out, func(i, j int) bool { return strings.ToLower(out[i].name) < strings.ToLower(out[j].name) })
	return out, true
}

func (s *ftpSess) list(cmd, arg string) {
	for strings.HasPrefix(arg, "-") { // "LIST -a"
		if i := strings.IndexByte(arg, ' '); i >= 0 {
			arg = strings.TrimSpace(arg[i+1:])
		} else {
			arg = ""
		}
	}
	target := s.cwd
	if arg != "" {
		target = s.abs(arg)
	}
	es, ok := s.entries(target)
	if !ok {
		s.say(550, "No such folder")
		return
	}
	s.say(150, "Here it comes")
	dc := s.data()
	if dc == nil {
		return
	}
	defer dc.Close()
	w := bufio.NewWriter(dc)
	for _, e := range es {
		switch cmd {
		case "NLST":
			fmt.Fprintf(w, "%s\r\n", e.name)
		case "MLSD":
			typ := "file"
			if e.dir {
				typ = "dir"
			}
			fmt.Fprintf(w, "type=%s;size=%d;modify=%s; %s\r\n", typ, e.size, e.mod.UTC().Format("20060102150405"), e.name)
		default:
			perm := "-rw-r--r--"
			if e.dir {
				perm = "drwxr-xr-x"
			}
			fmt.Fprintf(w, "%s 1 ftp ftp %d %s %s\r\n", perm, e.size, e.mod.Format("Jan _2 15:04"), e.name)
		}
	}
	w.Flush()
	s.say(226, "Done")
}

func (s *ftpSess) retr(arg string) {
	real, top, err := s.f.v.resolve(s.abs(arg))
	if err != nil || top || isDir(real) {
		s.say(550, "No such file")
		return
	}
	fl, err := os.Open(real)
	if err != nil {
		s.say(550, "Cannot open")
		return
	}
	defer fl.Close()
	if s.rest > 0 {
		_, _ = fl.Seek(s.rest, io.SeekStart)
	}
	s.rest = 0
	s.say(150, "Sending")
	dc := s.data()
	if dc == nil {
		return
	}
	defer dc.Close()
	defer HoldAwake()()
	if _, err := io.Copy(dc, fl); err != nil {
		s.say(426, "Transfer stopped")
		return
	}
	s.say(226, "Done")
}

func (s *ftpSess) stor(arg string, appendMode bool) {
	if !s.f.write() {
		s.say(550, "This folder is read-only")
		return
	}
	real, top, err := s.f.v.resolve(s.abs(arg))
	if err != nil || top || s.f.v.isShareRoot(s.abs(arg)) {
		s.say(550, "Not allowed here")
		return
	}
	flags := os.O_WRONLY | os.O_CREATE
	switch {
	case appendMode:
		flags |= os.O_APPEND
	case s.rest > 0:
	default:
		flags |= os.O_TRUNC
	}
	fl, err := os.OpenFile(real, flags, 0o644)
	if err != nil {
		s.say(550, "Cannot write")
		return
	}
	defer fl.Close()
	if s.rest > 0 {
		_, _ = fl.Seek(s.rest, io.SeekStart)
	}
	s.rest = 0
	s.say(150, "Ready")
	dc := s.data()
	if dc == nil {
		return
	}
	defer dc.Close()
	defer HoldAwake()()
	if _, err := io.Copy(fl, dc); err != nil {
		s.say(426, "Transfer stopped")
		return
	}
	s.say(226, "Done")
}

func (s *ftpSess) change(cmd, arg string) {
	if !s.f.write() {
		s.say(550, "This folder is read-only")
		return
	}
	vp := s.abs(arg)
	real, top, err := s.f.v.resolve(vp)
	if err != nil || top {
		s.say(550, "No such file")
		return
	}
	switch cmd {
	case "MKD", "XMKD":
		if s.f.v.isShareRoot(vp) || os.Mkdir(real, 0o755) != nil {
			s.say(550, "Cannot create")
			return
		}
		s.say(257, fmt.Sprintf("%q created", vp))
	case "DELE":
		if s.f.v.isShareRoot(vp) || isDir(real) || os.Remove(real) != nil {
			s.say(550, "Cannot delete")
			return
		}
		s.say(250, "Deleted")
	case "RMD", "XRMD":
		if s.f.v.isShareRoot(vp) || !isDir(real) || os.Remove(real) != nil {
			s.say(550, "Cannot remove (is it empty?)")
			return
		}
		s.say(250, "Removed")
	case "RNFR":
		if s.f.v.isShareRoot(vp) || !fileExists(real) {
			s.say(550, "Cannot rename")
			return
		}
		s.rnfr = real
		s.say(350, "Now the new name")
	case "RNTO":
		from := s.rnfr
		s.rnfr = ""
		if from == "" || s.f.v.isShareRoot(vp) || fileExists(real) || os.MkdirAll(filepath.Dir(real), 0o755) != nil || os.Rename(from, real) != nil {
			s.say(550, "Cannot rename")
			return
		}
		s.say(250, "Renamed")
	}
}
