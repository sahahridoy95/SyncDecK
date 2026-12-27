package core

import (
	"io/fs"
	"net/http"
	"os"
	"path"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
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
