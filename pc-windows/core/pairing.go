package core

import (
	"net/http"
	"strings"
	"time"
)

// RemovePeer forgets a paired device on this side.
func (c *Config) RemovePeer(id string) error {
	c.mu.Lock()
	defer c.mu.Unlock()
	if _, ok := c.Peers[id]; !ok {
		return nil
	}
	delete(c.Peers, id)
	return c.saveLocked()
}

// dropTwins removes older entries of the same device (same name and kind but an old id, which happens
// after a reinstall), so the history never fills up with copies of one phone.
func (c *Config) dropTwins(keep Peer) {
	c.mu.Lock()
	defer c.mu.Unlock()
	for id, p := range c.Peers {
		if id != keep.ID && p.Type == keep.Type && strings.EqualFold(p.Name, keep.Name) {
			delete(c.Peers, id)
		}
	}
	_ = c.saveLocked()
}

// apiUnpair: a paired device says "I forgot you", so we forget it too and nobody is stuck half-paired.
func (a *App) apiUnpair(w http.ResponseWriter, r *http.Request) {
	id := r.Header.Get("X-Peer-Id")
	if r.Method != http.MethodPost || !a.Cfg.CheckToken(id, r.Header.Get("X-Token")) {
		writeJSON(w, 401, map[string]any{"ok": false})
		return
	}
	_ = a.Cfg.RemovePeer(id)
	writeJSON(w, 200, map[string]any{"ok": true})
}

// uiForget: forget one device ({id}) or every device that is not online right now ({offline:true}).
func (a *App) uiForget(w http.ResponseWriter, r *http.Request) {
	var q struct {
		ID      string `json:"id"`
		Offline bool   `json:"offline"`
	}
	if readJSON(r, &q) != nil {
		writeJSON(w, 400, map[string]any{"ok": false, "error": "bad request"})
		return
	}
	var ids []string
	if q.Offline {
		a.Cfg.mu.Lock()
		for id := range a.Cfg.Peers {
			if _, on := a.Disc.Find(id); !on || !a.deviceOnline(id) {
				ids = append(ids, id)
			}
		}
		a.Cfg.mu.Unlock()
	} else if q.ID != "" {
		ids = []string{q.ID}
	}
	for _, id := range ids {
		if dev, ok := a.Disc.Find(id); ok && a.deviceOnline(id) {
			if req, err := a.authReq("POST", devURL(dev, "/api/unpair", nil), nil, dev); err == nil {
				if resp, err := (&http.Client{Timeout: 2 * time.Second}).Do(req); err == nil {
					resp.Body.Close()
				}
			}
		}
		_ = a.Cfg.RemovePeer(id)
	}
	writeJSON(w, 200, map[string]any{"ok": true, "removed": len(ids)})
}

func (a *App) deviceOnline(id string) bool {
	for _, d := range a.Disc.Online() {
		if d.ID == id {
			return true
		}
	}
	return false
}

// watchPairs checks every half minute that the devices we trust still trust us. When the other side was
// reinstalled or forgot us, we drop our copy, so the list shows "Pair" instead of a broken "Paired".
func (a *App) watchPairs() {
	go func() {
		for {
			time.Sleep(30 * time.Second)
			for _, d := range a.Disc.Online() {
				if !a.Cfg.IsPaired(d.ID) {
					continue
				}
				req, err := a.authReq("GET", devURL(d, "/api/ping", nil), nil, d)
				if err != nil {
					continue
				}
				resp, err := (&http.Client{Timeout: 3 * time.Second}).Do(req)
				if err != nil {
					continue
				}
				resp.Body.Close()
				if resp.StatusCode == 401 {
					_ = a.Cfg.RemovePeer(d.ID)
				}
			}
		}
	}()
}
