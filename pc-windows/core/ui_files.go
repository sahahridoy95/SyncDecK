package core

import (
	"net/http"
	"net/url"
	"time"
)

func (a *App) onlineDevice(id string) (Device, bool) {
	d, ok := a.Disc.Find(id)
	if !ok || time.Since(d.LastSeen) > onlineFor || !a.Cfg.IsPaired(id) {
		return Device{}, false
	}
	return d, true
}

func (a *App) uiBrowse(w http.ResponseWriter, r *http.Request) {
	dev, ok := a.onlineDevice(r.URL.Query().Get("id"))
	if !ok {
		writeJSON(w, 404, map[string]any{"ok": false, "error": "device is offline"})
		return
	}
	q := r.URL.Query()
	var out map[string]any
	var err error
	if q.Get("share") == "" {
		out, err = a.getJSON(dev, "/api/shares", nil)
	} else {
		out, err = a.getJSON(dev, "/api/list", url.Values{"share": {q.Get("share")}, "path": {q.Get("path")}})
	}
	if err != nil {
		writeJSON(w, 502, map[string]any{"ok": false, "error": err.Error()})
		return
	}
	writeJSON(w, 200, out)
}

func (a *App) uiPlayURL(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	dev, ok := a.onlineDevice(q.Get("id"))
	if !ok {
		writeJSON(w, 404, map[string]any{"ok": false})
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true, "url": a.PlayURL(dev, q.Get("share"), q.Get("path"))})
}

func (a *App) uiDownload(w http.ResponseWriter, r *http.Request) {
	var q struct{ ID, Share, Path string }
	if readJSON(r, &q) != nil {
		writeJSON(w, 400, map[string]any{"ok": false})
		return
	}
	dev, ok := a.onlineDevice(q.ID)
	if !ok {
		writeJSON(w, 404, map[string]any{"ok": false, "error": "device is offline"})
		return
	}
	a.Download(dev, q.Share, q.Path)
	writeJSON(w, 200, map[string]any{"ok": true})
}

func (a *App) uiSend(w http.ResponseWriter, r *http.Request) {
	var q struct{ ID string }
	if readJSON(r, &q) != nil {
		writeJSON(w, 400, map[string]any{"ok": false})
		return
	}
	dev, ok := a.onlineDevice(q.ID)
	if !ok {
		writeJSON(w, 404, map[string]any{"ok": false, "error": "device is offline"})
		return
	}
	file, err := PickFile()
	if err != nil {
		writeJSON(w, 500, map[string]any{"ok": false, "error": err.Error()})
		return
	}
	if file == "" {
		writeJSON(w, 200, map[string]any{"ok": true, "cancelled": true})
		return
	}
	if err := a.Send(dev, file); err != nil {
		writeJSON(w, 500, map[string]any{"ok": false, "error": err.Error()})
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true})
}

func (a *App) uiShareAdd(w http.ResponseWriter, r *http.Request) {
	dir, err := PickFolder()
	if err != nil {
		writeJSON(w, 500, map[string]any{"ok": false, "error": err.Error()})
		return
	}
	if dir != "" {
		if err := a.Cfg.AddShare(dir); err != nil {
			writeJSON(w, 400, map[string]any{"ok": false, "error": err.Error()})
			return
		}
	}
	writeJSON(w, 200, map[string]any{"ok": true})
}

func (a *App) uiShareRemove(w http.ResponseWriter, r *http.Request) {
	var q struct{ ID string }
	if readJSON(r, &q) != nil || a.Cfg.RemoveShare(q.ID) != nil {
		writeJSON(w, 400, map[string]any{"ok": false})
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true})
}
