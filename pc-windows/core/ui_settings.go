package core

import (
	"encoding/json"
	"net/http"
	"net/url"
	"strings"
)

// Version and Build are set at build time (see the GitHub Actions workflow).
var (
	Version = "dev"
	Build   = "0"
)

const (
	repoOwner = "sahahridoy95"
	repoName  = "syncdeck"
)

func (a *App) uiSettings(w http.ResponseWriter, r *http.Request) {
	var q struct {
		Mode      *string            `json:"mode"`
		Accent    *string            `json:"accent"`
		Paused    *bool              `json:"paused"`
		SchedOn   *bool              `json:"schedOn"`
		SchedFrom *string            `json:"schedFrom"`
		SchedTo   *string            `json:"schedTo"`
		PadKeys   *map[string]string `json:"padKeys"`
	}
	if readJSON(r, &q) != nil {
		writeJSON(w, 400, map[string]any{"ok": false})
		return
	}
	okMode := map[string]bool{"auto": true, "dark": true, "light": true}
	okAccent := map[string]bool{"cyan": true, "green": true, "violet": true, "orange": true, "blue": true}
	err := a.Cfg.Update(func(c *Config) {
		if q.Mode != nil && okMode[*q.Mode] {
			c.Mode = *q.Mode
		}
		if q.Accent != nil && okAccent[*q.Accent] {
			c.Accent = *q.Accent
		}
		if q.Paused != nil {
			c.Paused = *q.Paused
		}
		if q.SchedOn != nil {
			c.SchedOn = *q.SchedOn
		}
		if q.SchedFrom != nil {
			if _, ok := parseHM(*q.SchedFrom); ok {
				c.SchedFrom = *q.SchedFrom
			}
		}
		if q.SchedTo != nil {
			if _, ok := parseHM(*q.SchedTo); ok {
				c.SchedTo = *q.SchedTo
			}
		}
		if q.PadKeys != nil {
			c.PadKeys = map[string]string{}
			for k, v := range *q.PadKeys {
				if _, known := padDefault[k]; known && len(v) < 12 {
					c.PadKeys[k] = strings.ToLower(v)
				}
			}
		}
	})
	if err != nil {
		writeJSON(w, 500, map[string]any{"ok": false})
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true})
}

// uiCtl forwards a remote action from this PC's dashboard to a paired device.
func (a *App) uiCtl(w http.ResponseWriter, r *http.Request) {
	var raw map[string]any
	if readJSON(r, &raw) != nil {
		writeJSON(w, 400, map[string]any{"ok": false})
		return
	}
	id, _ := raw["id"].(string)
	dev, ok := a.onlineDevice(id)
	if !ok {
		writeJSON(w, 404, map[string]any{"ok": false, "error": "device is offline"})
		return
	}
	delete(raw, "id")
	if dev2, e := a.postCtl(dev, raw); e != nil {
		writeJSON(w, 502, map[string]any{"ok": false, "error": e.Error()})
	} else {
		writeJSON(w, 200, dev2)
	}
}

func (a *App) postCtl(dev Device, body map[string]any) (map[string]any, error) {
	b, _ := json.Marshal(body)
	req, err := a.authReq("POST", devURL(dev, "/api/ctl", nil), strings.NewReader(string(b)), dev)
	if err != nil {
		return nil, err
	}
	req.Header.Set("Content-Type", "application/json")
	resp, err := a.client.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	var out map[string]any
	_ = json.NewDecoder(resp.Body).Decode(&out)
	if out == nil {
		out = map[string]any{"ok": false}
	}
	return out, nil
}

// uiScreenURL gives the dashboard a link to another device's live screen.
func (a *App) uiScreenURL(w http.ResponseWriter, r *http.Request) {
	dev, ok := a.onlineDevice(r.URL.Query().Get("id"))
	if !ok {
		writeJSON(w, 404, map[string]any{"ok": false, "error": "device is offline"})
		return
	}
	q := url.Values{"pid": {a.Self.ID}, "tok": {a.Cfg.PeerToken(dev.ID)}}
	writeJSON(w, 200, map[string]any{"ok": true, "url": devURL(dev, "/api/screen", q)})
}
