package core

import (
	"encoding/json"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"sync"
)

// A shared drawing board: phones and tablets draw, the PC and TV show it.
// Also "drop a file on the dashboard to send it".

const (
	strokeMax = 800
	dropMax   = 4 << 30
)

type Stroke struct {
	Color string    `json:"c"`
	Width float64   `json:"w"`
	P     []float64 `json:"p"` // x,y pairs from 0 to 1
}

type canvasBox struct {
	mu      sync.Mutex
	version int
	strokes []Stroke
}

func validStroke(s *Stroke) bool {
	if s == nil || len(s.P) < 2 || len(s.P)%2 != 0 || len(s.P) > 1000 || len(s.Color) != 7 || s.Color[0] != '#' || s.Width < 1 || s.Width > 40 {
		return false
	}
	for _, c := range s.Color[1:] {
		if !(c >= '0' && c <= '9' || c >= 'a' && c <= 'f' || c >= 'A' && c <= 'F') {
			return false
		}
	}
	for _, v := range s.P {
		if !(v >= 0 && v <= 1) {
			return false
		}
	}
	return true
}

func (b *canvasBox) apply(op string, s *Stroke) bool {
	b.mu.Lock()
	defer b.mu.Unlock()
	switch op {
	case "add":
		if !validStroke(s) {
			return false
		}
		if len(b.strokes) >= strokeMax {
			b.strokes = b.strokes[1:]
		}
		b.strokes = append(b.strokes, *s)
	case "undo":
		if len(b.strokes) > 0 {
			b.strokes = b.strokes[:len(b.strokes)-1]
		}
	case "clear":
		b.strokes = nil
	default:
		return false
	}
	b.version++
	return true
}

func (a *App) canvasServe(w http.ResponseWriter, r *http.Request, mayWrite bool) {
	if r.Method == http.MethodPost {
		var q struct {
			Op     string  `json:"op"`
			Stroke *Stroke `json:"stroke"`
		}
		err := json.NewDecoder(io.LimitReader(r.Body, 64<<10)).Decode(&q)
		if !mayWrite {
			writeJSON(w, 403, map[string]any{"ok": false, "error": "this device may only look"})
			return
		}
		if err != nil || !a.canvas.apply(q.Op, q.Stroke) {
			writeJSON(w, 400, map[string]any{"ok": false, "error": "bad drawing"})
			return
		}
	}
	a.canvas.mu.Lock()
	defer a.canvas.mu.Unlock()
	writeJSON(w, 200, map[string]any{"ok": true, "version": a.canvas.version, "strokes": append([]Stroke{}, a.canvas.strokes...)})
}

func (a *App) apiCanvas(w http.ResponseWriter, r *http.Request) {
	id := r.Header.Get("X-Peer-Id")
	a.canvasServe(w, r, id != "" && levelRank(a.Cfg.PeerLevel(id)) >= 2)
}

func (a *App) uiCanvas(w http.ResponseWriter, r *http.Request) { a.canvasServe(w, r, true) }

func dropDir() string { return filepath.Join(os.TempDir(), "syncdeck-drop") }

// uiDrop takes a file dragged onto the dashboard and sends it to one device.
func (a *App) uiDrop(w http.ResponseWriter, r *http.Request) {
	fail := func(code int, msg string) { writeJSON(w, code, map[string]any{"ok": false, "error": msg}) }
	dev, ok := a.onlineDevice(r.URL.Query().Get("id"))
	if r.Method != http.MethodPost || !ok {
		fail(404, "that device is offline")
		return
	}
	if err := os.MkdirAll(dropDir(), 0o700); err != nil {
		fail(500, err.Error())
		return
	}
	dir, err := os.MkdirTemp(dropDir(), "f")
	if err != nil {
		fail(500, err.Error())
		return
	}
	path := uniquePath(dir, r.URL.Query().Get("name"))
	f, err := os.Create(path)
	if err != nil {
		fail(500, err.Error())
		return
	}
	n, err := io.Copy(f, io.LimitReader(r.Body, dropMax+1))
	if cerr := f.Close(); err == nil {
		err = cerr
	}
	if err != nil || n > dropMax {
		os.RemoveAll(dir)
		fail(400, "could not take that file")
		return
	}
	if err := a.Send(dev, path); err != nil {
		os.RemoveAll(dir)
		fail(500, err.Error())
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true})
}
