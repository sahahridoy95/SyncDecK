package core

import (
	"crypto/subtle"
	"encoding/xml"
	"fmt"
	"io"
	"mime"
	"net"
	"net/http"
	"net/url"
	"os"
	"path"
	"path/filepath"
	"strings"
	"time"
)

// A small WebDAV server: Windows can map it as a network drive (Z:), and Finder, Android file managers and VLC can open it.
type davServer struct {
	v     vfs
	user  string
	pass  string
	write func() bool
	srv   *http.Server
}

const davPort = 45460

func newDAV(v vfs, user, pass string, write func() bool) (*davServer, error) {
	ln, err := net.Listen("tcp", fmt.Sprintf(":%d", davPort))
	if err != nil {
		return nil, err
	}
	d := &davServer{v: v, user: user, pass: pass, write: write}
	d.srv = &http.Server{Handler: http.HandlerFunc(d.serve), ReadHeaderTimeout: 10 * time.Second}
	go d.srv.Serve(ln)
	return d, nil
}

func (d *davServer) stop() { d.srv.Close() }

func (d *davServer) auth(w http.ResponseWriter, r *http.Request) bool {
	ip := remoteIP(r)
	if loginGuard.Blocked(ip) {
		http.Error(w, "too many wrong passwords", http.StatusTooManyRequests)
		return false
	}
	u, p, ok := r.BasicAuth()
	if ok && subtle.ConstantTimeCompare([]byte(u), []byte(d.user)) == 1 && subtle.ConstantTimeCompare([]byte(p), []byte(d.pass)) == 1 {
		return true
	}
	if ok {
		loginGuard.Fail(ip)
	}
	w.Header().Set("WWW-Authenticate", `Basic realm="SyncDecK"`)
	http.Error(w, "sign in", http.StatusUnauthorized)
	return false
}

func xmlEsc(s string) string {
	var b strings.Builder
	_ = xml.EscapeText(&b, []byte(s))
	return b.String()
}

func hrefOf(vp string, dir bool) string {
	segs := strings.Split(strings.Trim(vp, "/"), "/")
	for i, s := range segs {
		segs[i] = url.PathEscape(s)
	}
	h := "/" + strings.Join(segs, "/")
	if vp == "/" || vp == "" {
		h = "/"
	}
	if dir && !strings.HasSuffix(h, "/") {
		h += "/"
	}
	return h
}

func (d *davServer) serve(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("DAV", "1, 2")
	w.Header().Set("MS-Author-Via", "DAV")
	if r.Method == http.MethodOptions {
		w.Header().Set("Allow", "OPTIONS, GET, HEAD, PUT, DELETE, MKCOL, MOVE, PROPFIND, PROPPATCH, LOCK, UNLOCK")
		w.WriteHeader(200)
		return
	}
	if !d.auth(w, r) {
		return
	}
	vp := path.Clean("/" + r.URL.Path)
	real, top, err := d.v.resolve(vp)
	if err != nil {
		http.NotFound(w, r)
		return
	}
	canWrite := d.write()
	needWrite := func() bool {
		if !canWrite || top || (r.Method != http.MethodPut && d.v.isShareRoot(vp)) {
			http.Error(w, "read-only", http.StatusForbidden)
			return false
		}
		return true
	}
	switch r.Method {
	case "PROPFIND":
		d.propfind(w, r, vp, real, top)
	case "PROPPATCH":
		w.Header().Set("Content-Type", `application/xml; charset="utf-8"`)
		w.WriteHeader(207)
		fmt.Fprintf(w, `<?xml version="1.0" encoding="utf-8"?><D:multistatus xmlns:D="DAV:"><D:response><D:href>%s</D:href><D:propstat><D:prop/><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response></D:multistatus>`, xmlEsc(hrefOf(vp, false)))
	case "LOCK":
		tok := "opaquelocktoken:" + randHex(8)
		w.Header().Set("Content-Type", `application/xml; charset="utf-8"`)
		w.Header().Set("Lock-Token", "<"+tok+">")
		fmt.Fprintf(w, `<?xml version="1.0" encoding="utf-8"?><D:prop xmlns:D="DAV:"><D:lockdiscovery><D:activelock><D:locktype><D:write/></D:locktype><D:lockscope><D:exclusive/></D:lockscope><D:depth>0</D:depth><D:timeout>Second-600</D:timeout><D:locktoken><D:href>%s</D:href></D:locktoken></D:activelock></D:lockdiscovery></D:prop>`, tok)
	case "UNLOCK":
		w.WriteHeader(204)
	case http.MethodGet, http.MethodHead:
		if top || isDir(real) {
			http.Error(w, "this is a folder; use a WebDAV client", http.StatusMethodNotAllowed)
			return
		}
		f, err := os.Open(real)
		if err != nil {
			http.NotFound(w, r)
			return
		}
		defer f.Close()
		st, _ := f.Stat()
		defer HoldAwake()()
		http.ServeContent(w, r, filepath.Base(real), st.ModTime(), f)
	case http.MethodPut:
		if !needWrite() {
			return
		}
		existed := fileExists(real)
		if err := os.MkdirAll(filepath.Dir(real), 0o755); err != nil {
			http.Error(w, "cannot write", 500)
			return
		}
		f, err := os.Create(real)
		if err != nil {
			http.Error(w, "cannot write", 500)
			return
		}
		defer HoldAwake()()
		_, cerr := io.Copy(f, r.Body)
		f.Close()
		if cerr != nil {
			os.Remove(real)
			http.Error(w, "upload stopped", 500)
			return
		}
		if existed {
			w.WriteHeader(204)
		} else {
			w.WriteHeader(201)
		}
	case "MKCOL":
		if !needWrite() {
			return
		}
		if fileExists(real) {
			w.WriteHeader(405)
			return
		}
		if os.Mkdir(real, 0o755) != nil {
			w.WriteHeader(409)
			return
		}
		w.WriteHeader(201)
	case http.MethodDelete:
		if !needWrite() {
			return
		}
		if !fileExists(real) {
			http.NotFound(w, r)
			return
		}
		if os.RemoveAll(real) != nil {
			http.Error(w, "cannot delete", 500)
			return
		}
		w.WriteHeader(204)
	case "MOVE":
		if !needWrite() {
			return
		}
		du, err := url.Parse(r.Header.Get("Destination"))
		if err != nil {
			http.Error(w, "bad destination", 400)
			return
		}
		dvp := path.Clean("/" + du.Path)
		dreal, dtop, err := d.v.resolve(dvp)
		if err != nil || dtop || d.v.isShareRoot(dvp) {
			http.Error(w, "bad destination", 403)
			return
		}
		if fileExists(dreal) {
			if strings.EqualFold(r.Header.Get("Overwrite"), "F") {
				w.WriteHeader(412)
				return
			}
			os.RemoveAll(dreal)
		}
		if os.MkdirAll(filepath.Dir(dreal), 0o755) != nil || os.Rename(real, dreal) != nil {
			http.Error(w, "cannot move", 500)
			return
		}
		w.WriteHeader(201)
	default:
		w.WriteHeader(http.StatusNotImplemented)
	}
}

func (d *davServer) propfind(w http.ResponseWriter, r *http.Request, vp, real string, top bool) {
	_, _ = io.Copy(io.Discard, io.LimitReader(r.Body, 1<<16))
	type item struct {
		vp   string
		dir  bool
		size int64
		mod  time.Time
	}
	var items []item
	if top {
		items = append(items, item{"/", true, 0, time.Now()})
	} else {
		st, err := os.Stat(real)
		if err != nil {
			http.NotFound(w, r)
			return
		}
		items = append(items, item{vp, st.IsDir(), st.Size(), st.ModTime()})
	}
	if r.Header.Get("Depth") != "0" {
		if top {
			for _, rt := range d.v.roots() {
				items = append(items, item{"/" + rt.Name, true, 0, time.Now()})
			}
		} else if items[0].dir {
			ds, _ := os.ReadDir(real)
			for _, e := range ds {
				st, err := e.Info()
				if err != nil {
					continue
				}
				items = append(items, item{path.Join(vp, e.Name()), e.IsDir(), st.Size(), st.ModTime()})
			}
		}
	}
	w.Header().Set("Content-Type", `application/xml; charset="utf-8"`)
	w.WriteHeader(207)
	var b strings.Builder
	b.WriteString(`<?xml version="1.0" encoding="utf-8"?><D:multistatus xmlns:D="DAV:">`)
	for _, it := range items {
		name := path.Base(it.vp)
		if it.vp == "/" {
			name = ""
		}
		b.WriteString("<D:response><D:href>" + xmlEsc(hrefOf(it.vp, it.dir)) + "</D:href><D:propstat><D:prop>")
		b.WriteString("<D:displayname>" + xmlEsc(name) + "</D:displayname>")
		b.WriteString("<D:getlastmodified>" + it.mod.UTC().Format(http.TimeFormat) + "</D:getlastmodified>")
		b.WriteString("<D:creationdate>" + it.mod.UTC().Format(time.RFC3339) + "</D:creationdate>")
		if it.dir {
			b.WriteString("<D:resourcetype><D:collection/></D:resourcetype>")
		} else {
			ct := mime.TypeByExtension(strings.ToLower(filepath.Ext(name)))
			if ct == "" {
				ct = "application/octet-stream"
			}
			b.WriteString("<D:resourcetype/><D:getcontentlength>" + fmt.Sprint(it.size) + "</D:getcontentlength><D:getcontenttype>" + xmlEsc(ct) + "</D:getcontenttype>")
		}
		b.WriteString("</D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>")
	}
	b.WriteString("</D:multistatus>")
	_, _ = io.WriteString(w, b.String())
}
