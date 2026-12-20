package core

import (
	"crypto/sha256"
	"encoding/hex"
	"fmt"
	"html"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"
)

const svcUser = "syncdeck"

// Services starts and stops the sharing servers. They are OFF until the user starts them
// and stop again when the app closes, so nothing stays open by accident.
type Services struct {
	mu   sync.Mutex
	a    *App
	ftp  *ftpServer
	fptP int
	dav  *davServer
	dlna *dlnaServer
}

func (a *App) svcPass() string {
	pass := ""
	_ = a.Cfg.Update(func(c *Config) {
		if c.SvcPass == "" {
			c.SvcPass = randHex(8)
		}
		pass = c.SvcPass
	})
	return pass
}

func (a *App) svcWrite() bool {
	a.Cfg.mu.Lock()
	defer a.Cfg.mu.Unlock()
	return a.Cfg.SvcWrite
}

func (a *App) services() *Services {
	if a.svc == nil {
		a.svc = &Services{a: a}
	}
	return a.svc
}

// Set starts or stops one service: "ftp", "dav" or "dlna".
func (s *Services) Set(kind string, on bool) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	v := vfs{s.a.Cfg}
	switch kind {
	case "ftp":
		if s.ftp != nil {
			s.ftp.stop()
			s.ftp = nil
		}
		if on {
			f, port, err := newFTP(v, svcUser, s.a.svcPass(), s.a.svcWrite)
			if err != nil {
				return fmt.Errorf("could not open the FTP port")
			}
			s.ftp, s.fptP = f, port
		}
	case "dav":
		if s.dav != nil {
			s.dav.stop()
			s.dav = nil
		}
		if on {
			d, err := newDAV(v, svcUser, s.a.svcPass(), s.a.svcWrite)
			if err != nil {
				return fmt.Errorf("could not open the WebDAV port")
			}
			s.dav = d
		}
	case "dlna":
		if s.dlna != nil {
			s.dlna.stop()
			s.dlna = nil
		}
		if on {
			d, err := newDLNA(v, s.a.Self.Name, s.a.Self.ID)
			if err != nil {
				return fmt.Errorf("could not open the media port")
			}
			s.dlna = d
		}
	default:
		return fmt.Errorf("unknown service")
	}
	return nil
}

func (s *Services) StopAll() {
	for _, k := range []string{"ftp", "dav", "dlna"} {
		_ = s.Set(k, false)
	}
}

func (s *Services) Status() map[string]any {
	s.mu.Lock()
	defer s.mu.Unlock()
	ip := localIP().String()
	out := map[string]any{"user": svcUser, "write": s.a.svcWrite(), "ip": ip}
	if s.ftp != nil {
		out["ftp"] = map[string]any{"on": true, "url": fmt.Sprintf("ftp://%s:%d", ip, s.fptP)}
	} else {
		out["ftp"] = map[string]any{"on": false}
	}
	if s.dav != nil {
		out["dav"] = map[string]any{"on": true, "url": fmt.Sprintf("http://%s:%d/", ip, davPort)}
	} else {
		out["dav"] = map[string]any{"on": false}
	}
	if s.dlna != nil {
		out["dlna"] = map[string]any{"on": true, "url": "Look for \"" + s.a.Self.Name + " (SyncDecK)\" in the TV's media app"}
	} else {
		out["dlna"] = map[string]any{"on": false}
	}
	if s.ftp != nil || s.dav != nil {
		out["pass"] = s.a.svcPass()
	}
	return out
}

// uiSvc: the PC window starts and stops the services and changes the read-only choice.
func (a *App) uiSvc(w http.ResponseWriter, r *http.Request) {
	if r.Method == http.MethodPost {
		var q struct {
			Kind  string `json:"kind"`
			On    *bool  `json:"on"`
			Write *bool  `json:"write"`
			Guest int    `json:"guest"`
		}
		if readJSON(r, &q) != nil {
			writeJSON(w, 400, map[string]any{"ok": false})
			return
		}
		if q.Write != nil {
			_ = a.Cfg.Update(func(c *Config) { c.SvcWrite = *q.Write })
		}
		if q.Guest > 0 {
			u := fmt.Sprintf("http://%s:%d/drop/%s", localIP(), a.HTTPPort, a.newLink("drop", "", q.Guest, 100000))
			writeJSON(w, 200, map[string]any{"ok": true, "url": u})
			return
		}
		if q.Kind != "" && q.On != nil {
			if err := a.services().Set(q.Kind, *q.On); err != nil {
				writeJSON(w, 200, map[string]any{"ok": false, "error": err.Error()})
				return
			}
		}
	}
	st := a.services().Status()
	st["ok"] = true
	writeJSON(w, 200, st)
}

// ---------- checksum ----------

func (a *App) apiSum(w http.ResponseWriter, r *http.Request) {
	p, err := a.Cfg.resolve(r.URL.Query().Get("share"), r.URL.Query().Get("path"))
	if err != nil {
		writeJSON(w, 404, map[string]any{"ok": false})
		return
	}
	f, err := os.Open(p)
	if err != nil {
		writeJSON(w, 404, map[string]any{"ok": false})
		return
	}
	defer f.Close()
	h := sha256.New()
	n, err := io.Copy(h, f)
	if err != nil {
		writeJSON(w, 500, map[string]any{"ok": false})
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true, "sha256": hex.EncodeToString(h.Sum(nil)), "size": n})
}

// ---------- one-time links and guest drop ----------

type link struct {
	kind    string // "get" or "drop"
	file    string
	expires time.Time
	left    int
}

func (a *App) newLink(kind, file string, minutes, uses int) string {
	a.linkMu.Lock()
	defer a.linkMu.Unlock()
	if a.links == nil {
		a.links = map[string]*link{}
	}
	for t, l := range a.links { // forget old ones
		if time.Now().After(l.expires) {
			delete(a.links, t)
		}
	}
	tok := randHex(12)
	a.links[tok] = &link{kind, file, time.Now().Add(time.Duration(minutes) * time.Minute), uses}
	return tok
}

func (a *App) takeLink(tok, kind string, consume bool) *link {
	a.linkMu.Lock()
	defer a.linkMu.Unlock()
	l := a.links[tok]
	if l == nil || l.kind != kind || time.Now().After(l.expires) || l.left <= 0 {
		return nil
	}
	if consume {
		l.left--
	}
	return l
}

// /s/<token>: one shared file for a limited time, no app needed on the other device.
func (a *App) linkGet(w http.ResponseWriter, r *http.Request) {
	tok := strings.TrimPrefix(r.URL.Path, "/s/")
	// players and browsers often probe or resume with extra requests; only a plain full request uses the link up
	l := a.takeLink(tok, "get", r.Header.Get("Range") == "" && r.Method == http.MethodGet)
	if l == nil {
		http.Error(w, "This link has expired", http.StatusGone)
		return
	}
	f, err := os.Open(l.file)
	if err != nil {
		http.NotFound(w, r)
		return
	}
	defer f.Close()
	st, _ := f.Stat()
	w.Header().Set("Content-Disposition", fmt.Sprintf("attachment; filename*=UTF-8''%s", strings.ReplaceAll(filepath.Base(l.file), " ", "%20")))
	defer HoldAwake()()
	http.ServeContent(w, r, filepath.Base(l.file), st.ModTime(), f)
}

const dropPage = `<!DOCTYPE html><meta name=viewport content="width=device-width,initial-scale=1"><title>Send files</title>
<body style="font:16px system-ui;background:#0B0D11;color:#E8EBF1;display:grid;place-items:center;min-height:100vh;margin:0">
<form method=post enctype=multipart/form-data style="background:#14181F;padding:28px;border-radius:18px;max-width:380px;width:90%%;text-align:center">
<h2 style="margin-top:0">Send files to %s</h2><p style="color:#8B94A5">Choose files and press Send.</p>
<input type=file name=f multiple required style="margin:12px 0;max-width:100%%"><br>
<button style="padding:12px 26px;border:0;border-radius:12px;background:#22D3EE;color:#04222A;font-weight:700;font-size:16px">Send</button>%s</form>`

// /drop/<token>: a guest opens this page in any browser and sends files to this PC for a short time.
func (a *App) linkDrop(w http.ResponseWriter, r *http.Request) {
	tok := strings.TrimPrefix(r.URL.Path, "/drop/")
	if a.takeLink(tok, "drop", false) == nil {
		http.Error(w, "This link has expired", http.StatusGone)
		return
	}
	if r.Method == http.MethodPost {
		mr, err := r.MultipartReader()
		if err != nil {
			http.Error(w, "bad upload", 400)
			return
		}
		n := 0
		defer HoldAwake()()
		for {
			part, err := mr.NextPart()
			if err != nil {
				break
			}
			if part.FileName() == "" {
				continue
			}
			dst := uniquePath(downloadDir(), part.FileName())
			f, err := os.Create(dst)
			if err != nil {
				continue
			}
			_, cerr := io.Copy(f, part)
			f.Close()
			if cerr != nil {
				os.Remove(dst)
				continue
			}
			n++
		}
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		fmt.Fprintf(w, dropPage, html.EscapeString(a.Self.Name), fmt.Sprintf(`<p style="color:#7CFC8A">%d file(s) received. Thank you!</p>`, n))
		return
	}
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	fmt.Fprintf(w, dropPage, html.EscapeString(a.Self.Name), "")
}
