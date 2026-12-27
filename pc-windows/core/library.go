package core

import (
	"encoding/json"
	"io/fs"
	"net"
	"net/http"
	"os"
	"path"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"time"
)

// The media library: one walk over the shared folders feeds the film wall,
// the photo timeline and the music player.

type MediaItem struct {
	Share string `json:"share"`
	Path  string `json:"path"`
	Name  string `json:"name"`
	Kind  string `json:"kind"` // video | photo | music
	At    int64  `json:"at"`
}

var mediaKinds = map[string]string{
	".mp4": "video", ".mkv": "video", ".webm": "video", ".mov": "video", ".avi": "video", ".m4v": "video",
	".jpg": "photo", ".jpeg": "photo", ".png": "photo", ".gif": "photo", ".webp": "photo",
	".mp3": "music", ".m4a": "music", ".flac": "music", ".wav": "music", ".ogg": "music", ".opus": "music",
	".pdf": "doc", ".txt": "doc", ".lrc": "lyrics",
}

const libraryMax = 3000

func scanLibrary(shares []string) []MediaItem {
	out := []MediaItem{}
	seen := 0
	for i, root := range shares {
		_ = filepath.WalkDir(root, func(p string, d fs.DirEntry, err error) error {
			seen++
			if seen > 50000 || len(out) >= libraryMax {
				return filepath.SkipAll
			}
			if err != nil {
				return nil
			}
			if d.IsDir() {
				if p != root && strings.HasPrefix(d.Name(), ".") {
					return filepath.SkipDir
				}
				return nil
			}
			kind := mediaKinds[strings.ToLower(path.Ext(d.Name()))]
			if kind == "" || !d.Type().IsRegular() {
				return nil
			}
			info, err := d.Info()
			if err != nil {
				return nil
			}
			rel, _ := filepath.Rel(root, p)
			out = append(out, MediaItem{strconv.Itoa(i), filepath.ToSlash(rel), d.Name(), kind, info.ModTime().Unix()})
			return nil
		})
	}
	sort.Slice(out, func(i, j int) bool { return out[i].At > out[j].At })
	return out
}

func (a *App) uiLibrary(w http.ResponseWriter, r *http.Request) {
	a.Cfg.mu.Lock()
	shares := append([]string{}, a.Cfg.Shares...)
	a.Cfg.mu.Unlock()
	writeJSON(w, 200, map[string]any{"ok": true, "items": scanLibrary(shares)})
}

type Channel struct {
	Name string `json:"name"`
	URL  string `json:"url"`
}

// parseM3U reads channel and radio lists; only web addresses are kept.
func parseM3U(text string, max int) []Channel {
	var out []Channel
	name := ""
	for _, line := range strings.Split(text, "\n") {
		line = strings.TrimSpace(line)
		switch {
		case strings.HasPrefix(line, "#EXTINF"):
			if i := strings.LastIndex(line, ","); i >= 0 {
				name = clip(line[i+1:], 60)
			}
		case strings.HasPrefix(line, "#") || line == "":
		default:
			if safeURL(line) && len(out) < max {
				if name == "" {
					name = clip(path.Base(line), 60)
				}
				out = append(out, Channel{name, line})
			}
			name = ""
		}
	}
	return out
}

func (a *App) uiChannels(w http.ResponseWriter, r *http.Request) {
	a.Cfg.mu.Lock()
	shares := append([]string{}, a.Cfg.Shares...)
	a.Cfg.mu.Unlock()
	items := []Channel{}
	files := 0
	for _, root := range shares {
		_ = filepath.WalkDir(root, func(p string, d fs.DirEntry, err error) error {
			if err != nil || d.IsDir() || !d.Type().IsRegular() {
				return nil
			}
			if e := strings.ToLower(filepath.Ext(p)); e != ".m3u" && e != ".m3u8" {
				return nil
			}
			if info, err := d.Info(); err != nil || info.Size() > 1<<20 {
				return nil
			}
			if b, err := os.ReadFile(p); err == nil {
				items = append(items, parseM3U(string(b), 500-len(items))...)
			}
			if files++; files >= 20 || len(items) >= 500 {
				return filepath.SkipAll
			}
			return nil
		})
	}
	writeJSON(w, 200, map[string]any{"ok": true, "items": items})
}

// uiPhotoAway sets a photo aside in a hidden folder next to it. Nothing is deleted.
func (a *App) uiPhotoAway(w http.ResponseWriter, r *http.Request) {
	var q struct{ Share, Path string }
	if r.Method != http.MethodPost || readJSON(r, &q) != nil {
		writeJSON(w, 400, map[string]any{"ok": false})
		return
	}
	full, err := a.Cfg.resolve(q.Share, q.Path)
	if fi, e := os.Lstat(full); err != nil || e != nil || !fi.Mode().IsRegular() || mediaKinds[strings.ToLower(filepath.Ext(full))] != "photo" {
		writeJSON(w, 404, map[string]any{"ok": false, "error": "photo not found"})
		return
	}
	dir := filepath.Join(filepath.Dir(full), ".syncdeck-removed")
	to := filepath.Join(dir, filepath.Base(full))
	if _, e := os.Lstat(to); e == nil {
		to = filepath.Join(dir, strconv.FormatInt(time.Now().UnixNano(), 10)+"-"+filepath.Base(full))
	}
	if err = os.MkdirAll(dir, 0o700); err == nil {
		err = os.Rename(full, to)
	}
	if err != nil {
		writeJSON(w, 500, map[string]any{"ok": false, "error": "could not move that photo"})
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true})
}

// uiAsk opens an upload page on another device, so its owner can pick a file for this PC.
func (a *App) uiAsk(w http.ResponseWriter, r *http.Request) {
	var q struct{ ID string }
	if r.Method != http.MethodPost || readJSON(r, &q) != nil {
		writeJSON(w, 400, map[string]any{"ok": false})
		return
	}
	dev, ok := a.onlineDevice(q.ID)
	if !ok {
		writeJSON(w, 404, map[string]any{"ok": false, "error": "device is offline"})
		return
	}
	url := "http://" + net.JoinHostPort(localIP().String(), strconv.Itoa(a.HTTPPort)) + "/drop/" + a.newLink("drop", "", 10, 20)
	out, err := a.postCtl(dev, map[string]any{"a": "open.url", "s": url})
	if err != nil || out["ok"] == false {
		writeJSON(w, 502, map[string]any{"ok": false, "error": "that device could not open the page"})
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true})
}

// uiSaveText saves an edited text file. The old version stays beside it as .bak.
func (a *App) uiSaveText(w http.ResponseWriter, r *http.Request) {
	var q struct{ Share, Path, Text string }
	if r.Method != http.MethodPost || json.NewDecoder(http.MaxBytesReader(w, r.Body, 1<<20)).Decode(&q) != nil {
		writeJSON(w, 400, map[string]any{"ok": false, "error": "that text is too large"})
		return
	}
	full, err := a.Cfg.resolve(q.Share, q.Path)
	ext := strings.ToLower(filepath.Ext(full))
	if fi, e := os.Lstat(full); err != nil || e != nil || !fi.Mode().IsRegular() || fi.Size() > 1<<20 || (ext != ".txt" && ext != ".lrc") {
		writeJSON(w, 404, map[string]any{"ok": false, "error": "text file not found"})
		return
	}
	old, err := os.ReadFile(full)
	// Remove first so that a link planted at the backup name is never written through.
	_ = os.Remove(full + ".bak")
	if err == nil {
		err = os.WriteFile(full+".bak", old, 0o600)
	}
	if err == nil {
		err = os.WriteFile(full, []byte(q.Text), 0o600)
	}
	if err != nil {
		writeJSON(w, 500, map[string]any{"ok": false, "error": "could not save"})
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true})
}

// uiOnce makes a download link for one shared file that works a single time.
func (a *App) uiOnce(w http.ResponseWriter, r *http.Request) {
	var q struct{ Share, Path string }
	if r.Method != http.MethodPost || readJSON(r, &q) != nil {
		writeJSON(w, 400, map[string]any{"ok": false})
		return
	}
	full, err := a.Cfg.resolve(q.Share, q.Path)
	if fi, e := os.Stat(full); err != nil || e != nil || fi.IsDir() {
		writeJSON(w, 404, map[string]any{"ok": false, "error": "file not found"})
		return
	}
	url := "http://" + net.JoinHostPort(localIP().String(), strconv.Itoa(a.HTTPPort)) + "/s/" + a.newLink("get", full, 30, 1)
	writeJSON(w, 200, map[string]any{"ok": true, "url": url})
}

// uiMedia plays one shared file inside the dashboard. Picture and player tags cannot
// send headers, so the dashboard token travels in the address; loopback only.
func (a *App) uiMedia(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	full, err := a.Cfg.resolve(q.Get("share"), q.Get("path"))
	if err != nil || mediaKinds[strings.ToLower(filepath.Ext(full))] == "" {
		http.NotFound(w, r)
		return
	}
	f, err := os.Open(full)
	if err != nil {
		http.NotFound(w, r)
		return
	}
	defer f.Close()
	st, err := f.Stat()
	if err != nil || st.IsDir() {
		http.NotFound(w, r)
		return
	}
	w.Header().Set("X-Content-Type-Options", "nosniff")
	http.ServeContent(w, r, st.Name(), st.ModTime(), f)
}
