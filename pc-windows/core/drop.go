package core

import (
	"io"
	"net/http"
	"os"
	"path/filepath"
)

const dropMax = 4 << 30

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
