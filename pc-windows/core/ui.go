package core

import (
	_ "embed"
	"encoding/json"
	"net"
	"net/http"
	"strings"
	"time"
)

//go:embed ui.html
var uiHTML string

// localHost rejects other host names that point at 127.0.0.1 (DNS rebinding by a web page).
func localHost(host string) bool {
	h := hostOf(host)
	return h == "127.0.0.1" || h == "localhost" || h == "::1"
}

// local restricts /ui/* to this PC (browser on 127.0.0.1) and requires the per-run token,
// so other devices or web pages cannot control the dashboard.
func (a *App) local(h http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		host, _, _ := net.SplitHostPort(r.RemoteAddr)
		ip := net.ParseIP(host)
		if ip == nil || !ip.IsLoopback() || !localHost(r.Host) || r.Header.Get("X-UI-Token") != a.uiToken {
			http.Error(w, "forbidden", http.StatusForbidden)
			return
		}
		h(w, r)
	}
}

// localQuery is local() for picture and player tags, which carry the token in the address.
func (a *App) localQuery(h http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		if t := r.URL.Query().Get("t"); t != "" && r.Method == http.MethodGet {
			r.Header.Set("X-UI-Token", t)
		}
		a.local(h)(w, r)
	}
}

func (a *App) index(w http.ResponseWriter, r *http.Request) {
	host, _, _ := net.SplitHostPort(r.RemoteAddr)
	if ip := net.ParseIP(host); r.URL.Path != "/" || ip == nil || !ip.IsLoopback() || !localHost(r.Host) {
		http.NotFound(w, r)
		return
	}
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	_, _ = w.Write([]byte(strings.Replace(uiHTML, "__UI_TOKEN__", a.uiToken, 1)))
}

// lvl gives the access level shown in the dashboard (all when unset).
func lvl(p Peer) string {
	if p.Level == "" {
		return LevelAll
	}
	return p.Level
}

func (a *App) uiState(w http.ResponseWriter, r *http.Request) {
	type dev struct {
		ID     string `json:"id"`
		Name   string `json:"name"`
		Type   string `json:"type"`
		IP     string `json:"ip"`
		Paired bool   `json:"paired"`
		Nick   string `json:"nick,omitempty"`
		Color  string `json:"color,omitempty"`
		Level  string `json:"level,omitempty"`
	}
	var devs []dev
	seen := map[string]bool{}
	for _, d := range a.Disc.Online() {
		seen[d.ID] = true
		pr := a.Cfg.PeerByID(d.ID)
		devs = append(devs, dev{d.ID, d.Name, d.Type, d.IP, a.Cfg.IsPaired(d.ID), pr.Nick, pr.Color, lvl(pr)})
	}
	a.Cfg.mu.Lock()
	var offline []dev
	for id, p := range a.Cfg.Peers {
		if !seen[id] {
			offline = append(offline, dev{p.ID, p.Name, p.Type, "", true, p.Nick, p.Color, lvl(p)})
		}
	}
	a.Cfg.mu.Unlock()
	st := map[string]any{
		"self":      a.Self,
		"view":      a.takeView(),
		"online":    devs,
		"offline":   offline,
		"speedCap":  a.Cfg.GetSpeedCap(),
		"shares":    a.Cfg.ShareList(),
		"transfers": a.Tr.List(),
		"settings": map[string]any{"mode": a.Cfg.Mode, "accent": a.Cfg.Accent, "paused": a.Cfg.Paused, "schedOn": a.Cfg.SchedOn,
			"schedFrom": a.Cfg.SchedFrom, "schedTo": a.Cfg.SchedTo, "active": a.Active(), "version": Version},
		"sys":       ReadSysInfo(),
		"stats":     a.Stats.Summary(),
		"newBuild":  availableBuild(),
		"autostart": map[string]any{"supported": AutostartSupported(), "enabled": AutostartEnabled()},
	}
	if code, from, ok := a.PendingCode(); ok {
		st["pending"] = map[string]any{"code": code, "from": from}
	}
	writeJSON(w, 200, st)
}

func (a *App) uiPairStart(w http.ResponseWriter, r *http.Request) {
	var q struct {
		ID string `json:"id"`
	}
	if readJSON(r, &q) != nil {
		writeJSON(w, 400, map[string]any{"ok": false, "error": "bad request"})
		return
	}
	dev, ok := a.Disc.Find(q.ID)
	if !ok || time.Since(dev.LastSeen) > onlineFor {
		writeJSON(w, 404, map[string]any{"ok": false, "error": "device not found"})
		return
	}
	if err := a.RequestPair(dev); err != nil {
		writeJSON(w, 502, map[string]any{"ok": false, "error": err.Error()})
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true})
}

func (a *App) uiPairConfirm(w http.ResponseWriter, r *http.Request) {
	var q struct {
		ID   string `json:"id"`
		Code string `json:"code"`
	}
	if readJSON(r, &q) != nil {
		writeJSON(w, 400, map[string]any{"ok": false, "error": "bad request"})
		return
	}
	dev, ok := a.Disc.Find(q.ID)
	if !ok {
		writeJSON(w, 404, map[string]any{"ok": false, "error": "device not found"})
		return
	}
	if err := a.ConfirmPair(dev, q.Code); err != nil {
		writeJSON(w, 403, map[string]any{"ok": false, "error": err.Error()})
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true})
}

func (a *App) uiSpeed(w http.ResponseWriter, r *http.Request) {
	var q struct {
		Cap string `json:"cap"`
	}
	if readJSON(r, &q) != nil || a.Cfg.SetSpeedCap(q.Cap) != nil {
		writeJSON(w, 400, map[string]any{"ok": false})
		return
	}
	a.applyCap()
	writeJSON(w, 200, map[string]any{"ok": true})
}

func (a *App) uiAutostart(w http.ResponseWriter, r *http.Request) {
	var q struct {
		On bool `json:"on"`
	}
	if readJSON(r, &q) != nil || SetAutostart(q.On) != nil {
		writeJSON(w, 400, map[string]any{"ok": false})
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true})
}

// uiTransfer pauses, resumes, cancels or clears a transfer row.
func (a *App) uiTransfer(w http.ResponseWriter, r *http.Request) {
	var q struct {
		ID     int    `json:"id"`
		Action string `json:"action"`
	}
	_ = json.NewDecoder(r.Body).Decode(&q)
	ok := true
	if q.Action == "clear-all" {
		a.Tr.ClearFinished()
	} else {
		ok = a.Tr.Control(q.ID, q.Action)
	}
	writeJSON(w, 200, map[string]any{"ok": ok})
}
