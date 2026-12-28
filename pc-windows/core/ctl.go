package core

import (
	"fmt"
	"net"
	"net/http"
	"strconv"
	"strings"
	"time"
)

// UDPInputPort carries fast, small packets: trackpad moves, scroll and game pad state.
const UDPInputPort = 45457

// AppEntry is something the remote can launch on this PC.
type AppEntry struct {
	ID   string `json:"id"`
	Name string `json:"name"`
}

// Active is false while the user switched SyncDecK off or inside the quiet window.
func (a *App) Active() bool {
	a.Cfg.mu.Lock()
	defer a.Cfg.mu.Unlock()
	if a.Cfg.Paused {
		return false
	}
	if a.Cfg.SchedOn && inWindow(time.Now(), a.Cfg.SchedFrom, a.Cfg.SchedTo) {
		return false
	}
	return true
}

func parseHM(s string) (int, bool) {
	p := strings.Split(s, ":")
	if len(p) != 2 {
		return 0, false
	}
	h, e1 := strconv.Atoi(p[0])
	m, e2 := strconv.Atoi(p[1])
	if e1 != nil || e2 != nil || h < 0 || h > 23 || m < 0 || m > 59 {
		return 0, false
	}
	return h*60 + m, true
}

// inWindow: is "now" inside the quiet window from..to (may cross midnight)?
func inWindow(now time.Time, from, to string) bool {
	f, ok1 := parseHM(from)
	t, ok2 := parseHM(to)
	if !ok1 || !ok2 || f == t {
		return false
	}
	n := now.Hour()*60 + now.Minute()
	if f < t {
		return n >= f && n < t
	}
	return n >= f || n < t
}

type ctlReq struct {
	A  string  `json:"a"`
	K  string  `json:"k"`
	S  string  `json:"s"`
	D  int     `json:"d"`
	N  int     `json:"n"`
	DX int     `json:"dx"`
	DY int     `json:"dy"`
	ID string  `json:"id"`
	V  float64 `json:"v"`
	X  float64 `json:"x"`
	Y  float64 `json:"y"`
	P  string  `json:"p"`
	T  string  `json:"t"`
}

// keyCombo presses keys like "ctrl+shift+esc": all down in order, then all up in reverse.
func keyCombo(k string) {
	parts := strings.Split(k, "+")
	for _, p := range parts {
		osKey(strings.TrimSpace(p), true)
	}
	for i := len(parts) - 1; i >= 0; i-- {
		osKey(strings.TrimSpace(parts[i]), false)
	}
}

// apiCtl: one endpoint for every remote action, used by phones and TVs (authenticated).
func (a *App) apiCtl(w http.ResponseWriter, r *http.Request) {
	var q ctlReq
	if r.Method == http.MethodGet {
		q.A = r.URL.Query().Get("a")
	} else if err := readJSON(r, &q); err != nil {
		writeJSON(w, 400, map[string]any{"ok": false, "error": "bad request"})
		return
	}
	out := map[string]any{"ok": true}
	switch q.A {
	case "state":
		b, hasB := osBrightnessGet()
		out["brightness"] = b
		out["canBrightness"] = hasB
		out["canPower"] = true
		out["platform"] = "windows"
		out["canInject"] = true
		out["canGame"] = gameAvailable()
		ready, pct, busy, gerr := EngineStatus()
		out["gameReady"] = ready
		out["gameBusy"] = busy
		out["gamePct"] = pct
		out["gameErr"] = gerr
		out["mac"] = primaryMAC()
		si := ReadSysInfo()
		out["cpu"] = si.CPU
		out["ramUsed"] = si.RAMUsed
		out["diskFree"] = si.DiskFree
		out["diskTotal"] = si.DiskTotal
		out["uptime"] = si.UptimeSec
	case "key":
		keyCombo(q.K)
	case "tasks":
		out["tasks"] = osTasks()
	case "kill":
		if !osKill(q.ID) {
			out["ok"] = false
			out["error"] = "could not close that program"
		}
	case "win":
		if !osWindow(q.ID, q.K) {
			out["ok"] = false
			out["error"] = "could not change that window"
		}
	case "ring":
		go osRing()
	case "notify":
		if s := strings.TrimSpace(q.S); s != "" && len(s) <= 500 {
			go osMessage(s)
		} else {
			out["ok"] = false
		}
	case "keydown":
		osKey(q.K, true)
	case "keyup":
		osKey(q.K, false)
	case "text":
		osText(q.S)
	case "move":
		osMouseMove(q.DX, q.DY)
	case "click":
		osMouseButton(q.K, true)
		osMouseButton(q.K, false)
	case "tap":
		osMouseAbs(q.X, q.Y)
		osMouseButton("l", true)
		osMouseButton("l", false)
	case "mdown":
		osMouseButton(q.K, true)
	case "mup":
		osMouseButton(q.K, false)
	case "scroll":
		osScroll(q.DY)
	case "media":
		osMedia(q.K)
	case "vol":
		osVolume(q.D)
	case "bright":
		if q.D != 0 {
			b, _ := osBrightnessGet()
			q.N = clamp(b+q.D, 0, 100)
		}
		if !osBrightnessSet(q.N) {
			out["ok"] = false
			out["error"] = "brightness not supported on this PC"
		}
	case "power":
		osPower(q.K)
	case "sleeptimer":
		out["at"] = a.SetSleepTimer(q.N, q.K)
	case "open.url":
		if !safeURL(q.S) || !osOpenURL(q.S) {
			out["ok"] = false
			out["error"] = "could not open that link"
		}
	case "clip.get":
		out["text"] = osClipGet()
	case "clip.set":
		osClipSet(q.S)
	case "fileop":
		if err := a.fileOp(q.ID, q.P, q.K, q.T); err != nil {
			out["ok"] = false
			out["error"] = err.Error()
		}
	case "sharelink":
		real, err := a.Cfg.resolve(q.ID, q.P)
		if err != nil || !fileExists(real) || isDir(real) {
			out["ok"] = false
			out["error"] = "no such file"
			break
		}
		mins := q.N
		if mins <= 0 || mins > 1440 {
			mins = 30
		}
		out["url"] = fmt.Sprintf("http://%s:%d/s/%s", localIP(), a.HTTPPort, a.newLink("get", real, mins, 3))
		out["minutes"] = mins
	case "guest":
		mins := q.N
		if mins <= 0 || mins > 240 {
			mins = 30
		}
		out["url"] = fmt.Sprintf("http://%s:%d/drop/%s", localIP(), a.HTTPPort, a.newLink("drop", "", mins, 100000))
		out["minutes"] = mins
	case "svc":
		for k, v := range a.services().Status() {
			out[k] = v
		}
	case "svcset":
		if err := a.services().Set(q.K, q.N == 1); err != nil {
			out["ok"] = false
			out["error"] = err.Error()
		}
	case "gameprep":
		EnsureEngine()
	case "games":
		out["games"] = osGames()
	case "launchgame":
		if err := osLaunchGame(q.ID); err != nil {
			out["ok"] = false
			out["error"] = "could not start that game"
		}
	case "apps":
		out["apps"] = osApps()
	case "launch":
		if err := osLaunch(q.ID); err != nil {
			out["ok"] = false
			out["error"] = "could not open"
		}
	default:
		writeJSON(w, 400, map[string]any{"ok": false, "error": "unknown action"})
		return
	}
	writeJSON(w, 200, out)
}

func clamp(v, lo, hi int) int {
	if v < lo {
		return lo
	}
	if v > hi {
		return hi
	}
	return v
}

// apiScreen streams this PC's screen as MJPEG (works in any player/browser, no cloud).
func (a *App) apiScreen(w http.ResponseWriter, r *http.Request) {
	maxW := 1280
	if v, err := strconv.Atoi(r.URL.Query().Get("w")); err == nil {
		maxW = clamp(v, 320, 1920)
	}
	fps := 12
	if v, err := strconv.Atoi(r.URL.Query().Get("fps")); err == nil {
		fps = clamp(v, 2, 30)
	}
	w.Header().Set("Content-Type", "multipart/x-mixed-replace; boundary=frame")
	w.Header().Set("Cache-Control", "no-store")
	fl, _ := w.(http.Flusher)
	tk := time.NewTicker(time.Second / time.Duration(fps))
	defer tk.Stop()
	for {
		jpg, err := osScreenJPEG(maxW, 70)
		if err != nil {
			return
		}
		if _, err := fmt.Fprintf(w, "--frame\r\nContent-Type: image/jpeg\r\nContent-Length: %d\r\n\r\n", len(jpg)); err != nil {
			return
		}
		if _, err := w.Write(jpg); err != nil {
			return
		}
		_, _ = w.Write([]byte("\r\n"))
		if fl != nil {
			fl.Flush()
		}
		select {
		case <-r.Context().Done():
			return
		case <-tk.C:
		}
	}
}

// ---------- UDP: trackpad and game pad ----------

// Packets are text: "pid|token|kind|a|b|c...". Unknown or unpaired senders are ignored.
func (a *App) StartInputUDP() error {
	pc, err := net.ListenPacket("udp4", fmt.Sprintf(":%d", UDPInputPort))
	if err != nil {
		return err
	}
	go func() {
		pad := &padState{}
		buf := make([]byte, 512)
		for {
			n, _, err := pc.ReadFrom(buf)
			if err != nil {
				return
			}
			a.handleInput(string(buf[:n]), pad)
		}
	}()
	a.inputConn = pc
	return nil
}

func (a *App) handleInput(pkt string, pad *padState) {
	p := strings.Split(pkt, "|")
	if len(p) < 4 || !a.Active() || !a.Cfg.CheckToken(p[0], p[1]) || a.Cfg.PeerLevel(p[0]) != LevelAll {
		return
	}
	num := func(i int) int {
		if i >= len(p) {
			return 0
		}
		v, _ := strconv.Atoi(p[i])
		return v
	}
	switch p[2] {
	case "m":
		osMouseMove(num(3), num(4))
	case "s":
		osScroll(num(3))
	case "pad":
		a.Cfg.mu.Lock()
		keys := a.Cfg.PadKeys
		a.Cfg.mu.Unlock()
		pad.apply(p[3:], keys)
	}
}

// ---------- game pad -> keys ----------

// Logical pad buttons. The phone sends which are down as a list of names.
var padDefault = map[string]string{
	"a": "space", "b": "e", "x": "r", "y": "q",
	"lb": "shift", "rb": "f", "lt": "rmouse", "rt": "lmouse",
	"back": "tab", "start": "esc", "ls": "ctrl", "rs": "v",
	"up": "up", "down": "down", "left": "left", "right": "right",
	"lu": "w", "ld": "s", "ll": "a", "lr": "d",
}

type padState struct{ down map[string]bool }

// apply: fields are "btn,btn,..." (held logical buttons) plus right-stick dx,dy for mouse look.
func (ps *padState) apply(f []string, keys map[string]string) {
	if ps.down == nil {
		ps.down = map[string]bool{}
	}
	now := map[string]bool{}
	if len(f) > 0 && f[0] != "" {
		for _, b := range strings.Split(f[0], ",") {
			now[b] = true
		}
	}
	keyOf := func(b string) string {
		if k, ok := keys[b]; ok && k != "" {
			return k
		}
		return padDefault[b]
	}
	press := func(b string, d bool) {
		k := keyOf(b)
		if k == "" {
			return
		}
		switch k {
		case "lmouse":
			osMouseButton("l", d)
		case "rmouse":
			osMouseButton("r", d)
		default:
			osKey(k, d)
		}
	}
	for b := range now {
		if !ps.down[b] {
			press(b, true)
		}
	}
	for b := range ps.down {
		if !now[b] {
			press(b, false)
		}
	}
	ps.down = now
	if len(f) >= 3 {
		dx, _ := strconv.Atoi(f[1])
		dy, _ := strconv.Atoi(f[2])
		if dx != 0 || dy != 0 {
			osMouseMove(dx, dy)
		}
	}
}
