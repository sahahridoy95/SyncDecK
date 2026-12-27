package core

import (
	"encoding/json"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"
)

// The home board: notes, to-dos, shopping, family calendar and reminders, kept on this PC
// and shown on every paired device.

const boardMax = 300

type BoardItem struct {
	ID   string `json:"id"`
	Kind string `json:"kind"` // note | todo | shop | event | remind
	Text string `json:"text"`
	At   int64  `json:"at,omitempty"` // unix seconds, for events and reminders
	Done bool   `json:"done"`
	By   string `json:"by"`
}

type Board struct {
	mu     sync.Mutex
	path   string
	items  []BoardItem
	loaded bool
}

type boardOp struct {
	Op   string `json:"op"` // add | toggle | del
	ID   string `json:"id"`
	Kind string `json:"kind"`
	Text string `json:"text"`
	At   int64  `json:"at"`
}

func (b *Board) load() {
	if b.loaded {
		return
	}
	b.loaded = true
	if b.path != "" {
		if d, err := os.ReadFile(b.path); err == nil {
			_ = json.Unmarshal(d, &b.items)
		}
	}
}

func (b *Board) save() {
	if b.path == "" {
		return
	}
	if d, err := json.Marshal(b.items); err == nil {
		if os.WriteFile(b.path+".tmp", d, 0o600) == nil {
			_ = os.Rename(b.path+".tmp", b.path)
		}
	}
}

func (b *Board) List() []BoardItem {
	b.mu.Lock()
	defer b.mu.Unlock()
	b.load()
	return append([]BoardItem{}, b.items...)
}

// Apply makes one change. It returns false when the change is not valid.
func (b *Board) Apply(o boardOp, by string) bool {
	b.mu.Lock()
	defer b.mu.Unlock()
	b.load()
	switch o.Op {
	case "add":
		switch o.Kind {
		case "note", "todo", "shop", "event", "remind":
		default:
			return false
		}
		t := []rune(strings.TrimSpace(o.Text))
		if len(t) == 0 || len(b.items) >= boardMax || (o.Kind == "remind" && o.At <= 0) {
			return false
		}
		if len(t) > 300 {
			t = t[:300]
		}
		b.items = append(b.items, BoardItem{ID: randHex(6), Kind: o.Kind, Text: string(t), At: o.At, By: by})
	case "toggle", "del":
		i := -1
		for n := range b.items {
			if b.items[n].ID == o.ID {
				i = n
			}
		}
		if i < 0 {
			return false
		}
		if o.Op == "del" {
			b.items = append(b.items[:i], b.items[i+1:]...)
		} else {
			b.items[i].Done = !b.items[i].Done
		}
	default:
		return false
	}
	b.save()
	return true
}

// Due lists reminders whose time has come and that are not ticked off.
func (b *Board) Due(now time.Time) []BoardItem {
	var out []BoardItem
	for _, it := range b.List() {
		if it.Kind == "remind" && !it.Done && it.At <= now.Unix() {
			out = append(out, it)
		}
	}
	return out
}

func boardPath(cfg *Config) string {
	if cfg.path == "" {
		return ""
	}
	return filepath.Join(filepath.Dir(cfg.path), "syncdeck-board.json")
}

func (a *App) boardServe(w http.ResponseWriter, r *http.Request, by string, mayWrite bool) {
	if r.Method == http.MethodPost {
		var o boardOp
		if readJSON(r, &o) != nil {
			writeJSON(w, 400, map[string]any{"ok": false, "error": "bad request"})
			return
		}
		if !mayWrite {
			writeJSON(w, 403, map[string]any{"ok": false, "error": "this device may only look"})
			return
		}
		if !a.Board.Apply(o, by) {
			writeJSON(w, 400, map[string]any{"ok": false, "error": "could not change the board"})
			return
		}
	}
	writeJSON(w, 200, map[string]any{"ok": true, "items": a.Board.List()})
}

func (a *App) apiBoard(w http.ResponseWriter, r *http.Request) {
	id := r.Header.Get("X-Peer-Id")
	if id == "" {
		id = r.URL.Query().Get("pid")
	}
	a.boardServe(w, r, a.peerLabel(id), levelRank(a.Cfg.PeerLevel(id)) >= 2)
}

func (a *App) uiBoard(w http.ResponseWriter, r *http.Request) { a.boardServe(w, r, a.Self.Name, true) }
