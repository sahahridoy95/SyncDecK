package core

import (
	"crypto/subtle"
	_ "embed"
	"encoding/json"
	"io"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"time"
)

// The live room: a page any phone, TV or computer on the home Wi-Fi opens from a
// QR code. One room gives the shared drawing board (see canvas.go), a chat and watching or listening together.
// It exists only after the PC starts it, needs its secret key, and ends by itself.

//go:embed room.html
var roomHTML []byte

const (
	roomLife = 3 * time.Hour
	roomChat = 200
)

type roomMsg struct {
	Name string `json:"name"`
	Text string `json:"text"`
}

type roomPlay struct {
	Name    string  `json:"name"`
	Kind    string  `json:"kind"`
	Seq     int     `json:"seq"`
	Playing bool    `json:"playing"`
	Pos     float64 `json:"pos"`
	at      time.Time
	file    string
}

type room struct {
	mu    sync.Mutex
	key   string
	until time.Time
	chat  []roomMsg
	chatN int // messages ever sent
	play  roomPlay
}

func (rm *room) start() string {
	rm.mu.Lock()
	defer rm.mu.Unlock()
	if rm.key == "" || time.Now().After(rm.until) {
		rm.key, rm.chat, rm.chatN, rm.play = randHex(12), nil, 0, roomPlay{}
	}
	rm.until = time.Now().Add(roomLife)
	return rm.key
}

func (rm *room) stop() {
	rm.mu.Lock()
	defer rm.mu.Unlock()
	rm.key, rm.chat, rm.play = "", nil, roomPlay{}
}

func (rm *room) ok(key string) bool {
	rm.mu.Lock()
	defer rm.mu.Unlock()
	return rm.key != "" && time.Now().Before(rm.until) && subtle.ConstantTimeCompare([]byte(key), []byte(rm.key)) == 1
}

func (rm *room) setFile(file, kind string) {
	rm.mu.Lock()
	defer rm.mu.Unlock()
	rm.play = roomPlay{Name: filepath.Base(file), Kind: kind, Seq: rm.play.Seq + 1, file: file, at: time.Now()}
}

type roomOp struct {
	Op      string  `json:"op"` // add | undo | clear (board), chat, play
	Stroke  *Stroke `json:"stroke"`
	Name    string  `json:"name"`
	Text    string  `json:"text"`
	Playing bool    `json:"playing"`
	Pos     float64 `json:"pos"`
	Seq     int     `json:"seq"`
}

func clip(s string, n int) string {
	r := []rune(strings.TrimSpace(s))
	if len(r) > n {
		r = r[:n]
	}
	return string(r)
}

func (rm *room) apply(o roomOp) bool {
	rm.mu.Lock()
	defer rm.mu.Unlock()
	switch o.Op {
	case "chat":
		t := clip(o.Text, 300)
		if t == "" {
			return false
		}
		rm.chat = append(rm.chat, roomMsg{clip(o.Name, 24), t})
		if len(rm.chat) > roomChat {
			rm.chat = rm.chat[1:]
		}
		rm.chatN++
	case "play":
		if o.Seq != rm.play.Seq || o.Pos < 0 || o.Pos > 1e6 {
			return false
		}
		rm.play.Playing, rm.play.Pos, rm.play.at = o.Playing, o.Pos, time.Now()
	default:
		return false
	}
	return true
}

// state is what the room page shows; the drawing is sent only when it has changed.
func (rm *room) state(board *canvasBox, seen int) map[string]any {
	rm.mu.Lock()
	p := rm.play
	if p.Playing {
		p.Pos += time.Since(p.at).Seconds()
	}
	out := map[string]any{"ok": true, "chat": append([]roomMsg{}, rm.chat...), "chatN": rm.chatN, "play": p}
	rm.mu.Unlock()
	board.mu.Lock()
	defer board.mu.Unlock()
	out["v"] = board.version
	if seen != board.version {
		out["lines"] = append([]Stroke{}, board.strokes...)
	}
	return out
}

func privateAddr(r *http.Request) bool {
	ip := net.ParseIP(remoteIP(r))
	return ip != nil && (ip.IsPrivate() || ip.IsLoopback() || ip.IsLinkLocalUnicast())
}

// guestRoom lets a request through only from the home network and with the room's key.
func (a *App) guestRoom(h http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("X-Content-Type-Options", "nosniff")
		w.Header().Set("Referrer-Policy", "no-referrer")
		w.Header().Set("Cache-Control", "no-store")
		if !a.Active() || !privateAddr(r) || !a.room.ok(r.URL.Query().Get("k")) {
			http.Error(w, "this room is closed", http.StatusForbidden)
			return
		}
		h(w, r)
	}
}

func (a *App) roomPage(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	_, _ = w.Write(roomHTML)
}

func (a *App) roomState(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	seen, err := strconv.Atoi(q.Get("v"))
	if err != nil {
		seen = -1
	}
	writeJSON(w, 200, a.room.state(&a.canvas, seen))
}

func (a *App) roomDo(w http.ResponseWriter, r *http.Request) {
	var o roomOp
	if r.Method != http.MethodPost || json.NewDecoder(io.LimitReader(r.Body, 64<<10)).Decode(&o) != nil || !a.roomApply(o) {
		writeJSON(w, 400, map[string]any{"ok": false})
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true})
}

func (a *App) roomApply(o roomOp) bool {
	switch o.Op {
	case "add", "undo", "clear":
		return a.canvas.apply(o.Op, o.Stroke)
	}
	return a.room.apply(o)
}

// roomMedia streams only the one file the PC put in the room.
func (a *App) roomMedia(w http.ResponseWriter, r *http.Request) {
	a.room.mu.Lock()
	file := a.room.play.file
	a.room.mu.Unlock()
	f, err := os.Open(file)
	if file == "" || err != nil {
		http.NotFound(w, r)
		return
	}
	defer f.Close()
	st, err := f.Stat()
	if err != nil || st.IsDir() {
		http.NotFound(w, r)
		return
	}
	http.ServeContent(w, r, st.Name(), st.ModTime(), f)
}

// uiRoom starts and stops the room from the PC dashboard.
func (a *App) uiRoom(w http.ResponseWriter, r *http.Request) {
	var q struct {
		Op, Share, Path string
		Pos             float64
	}
	if r.Method != http.MethodPost || readJSON(r, &q) != nil {
		writeJSON(w, 400, map[string]any{"ok": false})
		return
	}
	if q.Op == "stop" {
		a.room.stop()
		writeJSON(w, 200, map[string]any{"ok": true})
		return
	}
	var file, kind string
	if q.Op == "media" {
		full, err := a.Cfg.resolve(q.Share, q.Path)
		kind = mediaKinds[strings.ToLower(filepath.Ext(full))]
		if err != nil || (kind != "video" && kind != "music") {
			writeJSON(w, 400, map[string]any{"ok": false, "error": "pick a video or a song"})
			return
		}
		file = full
	}
	key := a.room.start()
	if file != "" {
		a.room.setFile(file, kind)
		if q.Pos > 0 {
			a.room.mu.Lock()
			a.room.play.Pos, a.room.play.Playing = q.Pos, true
			a.room.mu.Unlock()
		}
	}
	url := "http://" + net.JoinHostPort(localIP().String(), strconv.Itoa(a.HTTPPort)) + "/room?k=" + key
	if q.Op == "send" {
		n := 0
		for _, id := range a.Cfg.PeerIDs() {
			if d, ok := a.onlineDevice(id); ok {
				if res, err := a.postCtl(d, map[string]any{"a": "open.url", "s": url}); err == nil && res["ok"] != false {
					n++
				}
			}
		}
		writeJSON(w, 200, map[string]any{"ok": true, "url": url, "sent": n})
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true, "url": url})
}
