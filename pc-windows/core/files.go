package core

import (
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"os"
	"path"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"time"
)

// ---------- shared folders (config) ----------

type ShareInfo struct {
	ID   string `json:"id"`
	Name string `json:"name"`
	Path string `json:"path,omitempty"`
}

func (c *Config) ShareList() []ShareInfo {
	c.mu.Lock()
	defer c.mu.Unlock()
	out := make([]ShareInfo, 0, len(c.Shares))
	for i, p := range c.Shares {
		out = append(out, ShareInfo{ID: strconv.Itoa(i), Name: filepath.Base(p), Path: p})
	}
	return out
}

func (c *Config) AddShare(p string) error {
	c.mu.Lock()
	defer c.mu.Unlock()
	st, err := os.Stat(p)
	if err != nil || !st.IsDir() {
		return errors.New("not a folder")
	}
	for _, s := range c.Shares {
		if s == p {
			return nil
		}
	}
	c.Shares = append(c.Shares, p)
	return c.saveLocked()
}

func (c *Config) RemoveShare(id string) error {
	c.mu.Lock()
	defer c.mu.Unlock()
	i, err := strconv.Atoi(id)
	if err != nil || i < 0 || i >= len(c.Shares) {
		return os.ErrInvalid
	}
	c.Shares = append(c.Shares[:i], c.Shares[i+1:]...)
	return c.saveLocked()
}

func (c *Config) PeerToken(id string) string {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.Peers[id].Token
}

func (c *Config) PeerName(id string) string {
	c.mu.Lock()
	defer c.mu.Unlock()
	if p, ok := c.Peers[id]; ok {
		return p.Name
	}
	return id
}

// resolve maps (share id, relative path) to a real path that can never leave the shared folder.
func (c *Config) resolve(shareID, rel string) (string, error) {
	c.mu.Lock()
	defer c.mu.Unlock()
	i, err := strconv.Atoi(shareID)
	if err != nil || i < 0 || i >= len(c.Shares) {
		return "", errors.New("unknown share")
	}
	clean := path.Clean("/" + strings.ReplaceAll(rel, "\\", "/"))
	return filepath.Join(c.Shares[i], filepath.FromSlash(clean)), nil
}

func downloadDir() string {
	home, err := os.UserHomeDir()
	if err != nil {
		home = "."
	}
	d := filepath.Join(home, "Downloads", "SyncDecK")
	_ = os.MkdirAll(d, 0o755)
	return d
}

func uniquePath(dir, name string) string {
	name = filepath.Base(name)
	if name == "." || name == string(filepath.Separator) || name == "" {
		name = "file"
	}
	ext := filepath.Ext(name)
	base := strings.TrimSuffix(name, ext)
	p := filepath.Join(dir, name)
	for i := 1; ; i++ {
		if _, err := os.Stat(p); os.IsNotExist(err) {
			return p
		}
		p = filepath.Join(dir, fmt.Sprintf("%s (%d)%s", base, i, ext))
	}
}

// ---------- server side: other devices use these ----------

// authed accepts the pairing token in headers (apps/players) or, for plain reads only, in the URL (browser playback).
// It also checks what the paired device is allowed to do.
func (a *App) authed(h http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		id, tok := r.Header.Get("X-Peer-Id"), r.Header.Get("X-Token")
		if id == "" && (r.Method == http.MethodGet || r.Method == http.MethodHead) {
			id, tok = r.URL.Query().Get("pid"), r.URL.Query().Get("tok")
		}
		w.Header().Set("X-Content-Type-Options", "nosniff")
		if !a.Active() {
			writeJSON(w, 503, map[string]any{"ok": false, "error": "switched off"})
			return
		}
		if !a.Cfg.CheckToken(id, tok) {
			writeJSON(w, 401, map[string]any{"ok": false, "error": "not paired"})
			return
		}
		if levelRank(a.Cfg.PeerLevel(id)) < needRank(r.URL.Path) {
			a.Sec.Add("denied", a.peerLabel(id)+" tried "+r.URL.Path+" without permission")
			writeJSON(w, 403, map[string]any{"ok": false, "error": "no permission"})
			return
		}
		h(w, r)
	}
}

func (a *App) peerLabel(id string) string {
	if p := a.Cfg.PeerByID(id); p.ID != "" {
		if p.Nick != "" {
			return p.Nick
		}
		return p.Name
	}
	return "unknown device"
}

func (a *App) apiShares(w http.ResponseWriter, r *http.Request) {
	l := a.Cfg.ShareList()
	for i := range l {
		l[i].Path = "" // never reveal real paths
	}
	writeJSON(w, 200, map[string]any{"shares": l})
}

type entry struct {
	Name string `json:"name"`
	Dir  bool   `json:"dir"`
	Size int64  `json:"size"`
	Mod  int64  `json:"mod"`
}

func (a *App) apiList(w http.ResponseWriter, r *http.Request) {
	full, err := a.Cfg.resolve(r.URL.Query().Get("share"), r.URL.Query().Get("path"))
	if err != nil {
		writeJSON(w, 404, map[string]any{"ok": false, "error": err.Error()})
		return
	}
	items, err := os.ReadDir(full)
	if err != nil {
		writeJSON(w, 404, map[string]any{"ok": false, "error": "cannot open folder"})
		return
	}
	out := []entry{}
	for _, it := range items {
		e := entry{Name: it.Name(), Dir: it.IsDir()}
		info, err := it.Info()
		if err != nil {
			continue
		}
		if it.Type()&os.ModeSymlink != 0 || it.Type()&os.ModeIrregular != 0 {
			// shortcuts and junctions (like Documents) must open as folders
			st, err := os.Stat(filepath.Join(full, it.Name()))
			if err != nil {
				continue
			}
			e.Dir = st.IsDir()
			info = st
		}
		if !e.Dir {
			e.Size = info.Size()
		}
		e.Mod = info.ModTime().Unix()
		out = append(out, e)
	}
	sort.Slice(out, func(i, j int) bool {
		if out[i].Dir != out[j].Dir {
			return out[i].Dir
		}
		return strings.ToLower(out[i].Name) < strings.ToLower(out[j].Name)
	})
	writeJSON(w, 200, map[string]any{"ok": true, "entries": out})
}

// apiFile streams straight from disk. http.ServeContent answers Range requests with 206 Partial Content,
// which is what lets video players seek and stream without waiting for the whole file.
func (a *App) apiFile(w http.ResponseWriter, r *http.Request) {
	full, err := a.Cfg.resolve(r.URL.Query().Get("share"), r.URL.Query().Get("path"))
	if err != nil {
		http.NotFound(w, r)
		return
	}
	f, err := os.Open(full)
	if err != nil {
		http.NotFound(w, r)
		return
	}
	defer f.Close()
	defer HoldAwake()()
	st, err := f.Stat()
	if err != nil || st.IsDir() {
		http.NotFound(w, r)
		return
	}
	var tr *Transfer
	if r.Header.Get("Range") == "" { // whole-file download: show it in the queue
		tr = a.Tr.Add(st.Name(), a.Cfg.PeerName(r.Header.Get("X-Peer-Id")), "up", st.Size())
	}
	tw := &throttledWriter{w: w, lim: a.Lim}
	var body io.ReadSeeker = f
	if tr != nil {
		body = &countSeeker{ReadSeeker: f, add: func(n int) { a.Tr.Progress(tr, n) }, gate: func() error { return a.Tr.Gate(tr) }}
	}
	http.ServeContent(tw, r, st.Name(), st.ModTime(), body)
	if tr != nil {
		if tr.Done >= tr.Total {
			a.Tr.Finish(tr, nil)
		} else {
			a.Tr.Finish(tr, errors.New("stopped"))
		}
	}
}

type countSeeker struct {
	io.ReadSeeker
	add  func(int)
	gate func() error
}

func (c *countSeeker) Read(p []byte) (int, error) {
	if c.gate != nil {
		if err := c.gate(); err != nil {
			return 0, err
		}
	}
	n, err := c.ReadSeeker.Read(p)
	if n > 0 {
		c.add(n)
	}
	return n, err
}

// apiUpload receives a file straight to disk (no RAM spike).
func (a *App) apiUpload(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPut {
		writeJSON(w, 405, map[string]any{"ok": false})
		return
	}
	name := r.URL.Query().Get("name")
	dst := uniquePath(downloadDir(), name)
	tmp := dst + ".part"
	f, err := os.Create(tmp)
	if err != nil {
		writeJSON(w, 500, map[string]any{"ok": false, "error": "cannot save"})
		return
	}
	tr := a.Tr.Add(filepath.Base(dst), a.Cfg.PeerName(r.Header.Get("X-Peer-Id")), "down", r.ContentLength)
	body := &throttledReader{r: r.Body, lim: a.Lim, cb: func(n int) { a.Tr.Progress(tr, n) }, gate: func() error { return a.Tr.Gate(tr) }}
	n, err := io.Copy(f, body)
	f.Close()
	if err == nil && r.ContentLength >= 0 && n != r.ContentLength {
		err = errors.New("incomplete")
	}
	if err != nil {
		os.Remove(tmp)
		a.Tr.Finish(tr, err)
		writeJSON(w, 500, map[string]any{"ok": false, "error": err.Error()})
		return
	}
	if err := os.Rename(tmp, dst); err != nil {
		a.Tr.Finish(tr, err)
		writeJSON(w, 500, map[string]any{"ok": false})
		return
	}
	a.Tr.Finish(tr, nil)
	writeJSON(w, 200, map[string]any{"ok": true, "saved": filepath.Base(dst)})
}

// ---------- client side ----------

func (a *App) authReq(method, u string, body io.Reader, dev Device) (*http.Request, error) {
	req, err := http.NewRequest(method, u, body)
	if err != nil {
		return nil, err
	}
	req.Header.Set("X-Peer-Id", a.Self.ID)
	req.Header.Set("X-Token", a.Cfg.PeerToken(dev.ID))
	return req, nil
}

func devURL(dev Device, p string, q url.Values) string {
	u := "http://" + net.JoinHostPort(dev.IP, strconv.Itoa(dev.Port)) + p
	if len(q) > 0 {
		u += "?" + q.Encode()
	}
	return u
}

// PlayURL is a link a normal browser can open to stream a file from another device.
func (a *App) PlayURL(dev Device, share, rel string) string {
	q := url.Values{"share": {share}, "path": {rel}, "pid": {a.Self.ID}, "tok": {a.Cfg.PeerToken(dev.ID)}}
	return devURL(dev, "/api/file", q)
}

func (a *App) getJSON(dev Device, p string, q url.Values) (map[string]any, error) {
	req, err := a.authReq("GET", devURL(dev, p, q), nil, dev)
	if err != nil {
		return nil, err
	}
	resp, err := a.client.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	var out map[string]any
	_ = json.NewDecoder(io.LimitReader(resp.Body, 4<<20)).Decode(&out)
	if resp.StatusCode != 200 {
		msg, _ := out["error"].(string)
		if msg == "" {
			msg = "device refused (" + resp.Status + ")"
		}
		return nil, errors.New(msg)
	}
	return out, nil
}

// Download pulls one file to Downloads\SyncDecK in the background. If the connection drops it
// asks the other device to continue from where it stopped (up to three more tries).
func (a *App) Download(dev Device, share, rel string) {
	name := path.Base(rel)
	tr := a.Tr.Add(name, dev.Name, "down", 0)
	go func() {
		dst := uniquePath(downloadDir(), name)
		f, err := os.Create(dst + ".part")
		if err != nil {
			a.Tr.Finish(tr, err)
			return
		}
		total := int64(-1)
		var lastErr error
		for attempt := 0; attempt < 4; attempt++ {
			if attempt > 0 {
				time.Sleep(time.Duration(attempt) * 2 * time.Second)
				if a.Tr.Gate(tr) != nil {
					lastErr = errCancelled
					break
				}
			}
			have := a.Tr.Have(tr)
			req, e := a.authReq("GET", devURL(dev, "/api/file", url.Values{"share": {share}, "path": {rel}}), nil, dev)
			if e != nil {
				lastErr = e
				break
			}
			if have > 0 {
				req.Header.Set("Range", fmt.Sprintf("bytes=%d-", have))
			}
			resp, e := a.stream.Do(req)
			if e != nil {
				lastErr = e
				continue
			}
			if have > 0 && resp.StatusCode == http.StatusOK { // range ignored: start again from zero
				_ = f.Truncate(0)
				_, _ = f.Seek(0, io.SeekStart)
				a.Tr.Reset(tr)
				have = 0
			} else if resp.StatusCode != http.StatusOK && resp.StatusCode != http.StatusPartialContent {
				resp.Body.Close()
				lastErr = errors.New("device refused")
				if resp.StatusCode >= 400 && resp.StatusCode < 500 {
					break
				}
				continue
			}
			if total < 0 && resp.ContentLength >= 0 {
				total = have + resp.ContentLength
				tr.Total = total
			}
			_, e = io.Copy(f, &throttledReader{r: resp.Body, lim: a.Lim, cb: func(n int) { a.Tr.Progress(tr, n) }, gate: func() error { return a.Tr.Gate(tr) }})
			resp.Body.Close()
			if e == nil {
				lastErr = nil
				break
			}
			lastErr = e
			if e == errCancelled {
				break
			}
		}
		f.Close()
		if lastErr == nil && total >= 0 && a.Tr.Have(tr) != total {
			lastErr = errors.New("incomplete")
		}
		if lastErr != nil {
			os.Remove(dst + ".part")
			a.Tr.Finish(tr, lastErr)
			return
		}
		a.Tr.Finish(tr, os.Rename(dst+".part", dst))
	}()
}

// Send pushes a local file to another device in the background.
func (a *App) Send(dev Device, file string) error {
	f, err := os.Open(file)
	if err != nil {
		return err
	}
	st, err := f.Stat()
	if err != nil || st.IsDir() {
		f.Close()
		return errors.New("not a file")
	}
	tr := a.Tr.Add(st.Name(), dev.Name, "up", st.Size())
	go func() {
		defer f.Close()
		body := &throttledReader{r: f, lim: a.Lim, cb: func(n int) { a.Tr.Progress(tr, n) }, gate: func() error { return a.Tr.Gate(tr) }}
		req, err := a.authReq("PUT", devURL(dev, "/api/upload", url.Values{"name": {st.Name()}}), body, dev)
		if err != nil {
			a.Tr.Finish(tr, err)
			return
		}
		req.ContentLength = st.Size()
		resp, err := a.stream.Do(req)
		if err != nil {
			a.Tr.Finish(tr, err)
			return
		}
		resp.Body.Close()
		if resp.StatusCode != 200 {
			a.Tr.Finish(tr, errors.New("device refused"))
			return
		}
		a.Tr.Finish(tr, nil)
	}()
	return nil
}

// fileOp renames, deletes or creates a folder inside a shared folder. It can never touch the share root or anything outside it.
func (a *App) fileOp(share, rel, op, to string) error {
	clean := path.Clean("/" + strings.ReplaceAll(rel, "\\", "/"))
	if clean == "/" {
		return errors.New("not allowed")
	}
	full, err := a.Cfg.resolve(share, rel)
	if err != nil {
		return err
	}
	switch op {
	case "delete":
		return os.RemoveAll(full)
	case "rename":
		if to == "" || strings.ContainsAny(to, "/\\") || to == "." || to == ".." {
			return errors.New("bad name")
		}
		return os.Rename(full, filepath.Join(filepath.Dir(full), to))
	case "mkdir":
		if to == "" || strings.ContainsAny(to, "/\\") || to == "." || to == ".." {
			return errors.New("bad name")
		}
		return os.Mkdir(filepath.Join(full, to), 0o755)
	}
	return errors.New("unknown")
}
