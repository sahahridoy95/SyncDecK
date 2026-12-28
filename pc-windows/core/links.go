package core

import (
	"crypto/sha256"
	"encoding/hex"
	"fmt"
	"html"
	"io"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"time"
)

// uiGuest makes a short-lived link that lets a guest send files to this PC.
func (a *App) uiGuest(w http.ResponseWriter, r *http.Request) {
	var q struct {
		Guest int `json:"guest"`
	}
	if r.Method != http.MethodPost || readJSON(r, &q) != nil || q.Guest <= 0 || q.Guest > 240 {
		writeJSON(w, 400, map[string]any{"ok": false})
		return
	}
	u := fmt.Sprintf("http://%s:%d/drop/%s", localIP(), a.HTTPPort, a.newLink("drop", "", q.Guest, 100000))
	writeJSON(w, 200, map[string]any{"ok": true, "url": u})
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

// localIPFor returns this PC's address on the network that reaches `peer`.
func localIPFor(peer net.IP) net.IP {
	if peer != nil && !peer.IsLoopback() {
		if c, err := net.Dial("udp4", net.JoinHostPort(peer.String(), "9")); err == nil {
			defer c.Close()
			if a, ok := c.LocalAddr().(*net.UDPAddr); ok {
				return a.IP
			}
		}
	}
	return localIP()
}

func localIP() net.IP {
	if c, err := net.Dial("udp4", "192.0.2.1:9"); err == nil {
		defer c.Close()
		if a, ok := c.LocalAddr().(*net.UDPAddr); ok {
			return a.IP
		}
	}
	ifs, _ := net.InterfaceAddrs()
	for _, a := range ifs {
		if n, ok := a.(*net.IPNet); ok && !n.IP.IsLoopback() && n.IP.To4() != nil {
			return n.IP
		}
	}
	return net.IPv4(127, 0, 0, 1)
}

func fileExists(p string) bool { _, err := os.Stat(p); return err == nil }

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

func isDir(p string) bool { st, err := os.Stat(p); return err == nil && st.IsDir() }
