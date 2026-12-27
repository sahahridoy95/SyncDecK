package core

import (
	"bytes"
	"crypto/subtle"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"sync"
	"time"
)

const (
	pairTTL         = 120 * time.Second
	pairMaxAttempts = 5
)

type pending struct {
	Code     string
	PeerID   string
	PeerName string
	PeerType string
	Expires  time.Time
	Attempts int
}

// App ties together config, discovery, pairing and the local HTTP server.
type App struct {
	Cfg      *Config
	Self     Self
	Disc     *Discovery
	UDPPort  int
	HTTPPort int

	pairMu   sync.Mutex
	pend     *pending
	uiToken  string
	srv      *http.Server
	client   *http.Client // short timeout, for small requests
	stream   *http.Client // no overall timeout, for big files
	Lim      *Limiter
	Tr       *Transfers
	Stats    *Stats
	Sec      *SecLog
	sleep    sleepTimer
	guard    *pairGuard
	Board    *Board
	backup   backupBox
	routines routineBox
	room     room
	canvas   canvasBox
	quit     chan struct{}

	inputConn net.PacketConn
	svc       *Services
	linkMu    sync.Mutex
	links     map[string]*link
}

func New(cfg *Config, udpPort, httpPort int) *App {
	self := Self{ID: cfg.DeviceID, Name: cfg.DeviceName, Type: "pc"}
	a := &App{
		Cfg: cfg, Self: self, UDPPort: udpPort, HTTPPort: httpPort,
		Disc:    NewDiscovery(self, udpPort, httpPort),
		uiToken: randHex(16),
		client:  &http.Client{Timeout: 5 * time.Second},
		stream:  &http.Client{},
		Lim:     &Limiter{},
		Tr:      &Transfers{},
		Sec:     &SecLog{},
		guard:   newPairGuard(),
	}
	sp := ""
	if cfg.path != "" {
		sp = filepath.Join(filepath.Dir(cfg.path), "syncdeck-stats.json")
	}
	a.Stats = NewStats(sp)
	a.Board = &Board{path: boardPath(cfg)}
	if cfg.path != "" {
		a.backup.path = filepath.Join(filepath.Dir(cfg.path), "syncdeck-backup.json")
	}
	a.backup.load()
	a.routines.path = routinePath(cfg)
	a.routines.load()
	a.Tr.OnDone = a.Stats.Record
	a.applyCap()
	a.Disc.Mute = func() bool { return !a.Active() }
	return a
}

func (a *App) DashboardURL() string { return fmt.Sprintf("http://127.0.0.1:%d/", a.HTTPPort) }

func (a *App) Start() error {
	ln, err := net.Listen("tcp", fmt.Sprintf(":%d", a.HTTPPort))
	if err != nil {
		return err
	}
	a.srv = &http.Server{Handler: a.Handler(), ReadHeaderTimeout: 10 * time.Second}
	go a.srv.Serve(ln)
	a.watchPairs()
	_ = os.RemoveAll(dropDir()) // files left from the last run
	a.quit = make(chan struct{})
	go a.watchBackup(a.quit)
	go a.watchReminders(a.quit)
	go a.watchRoutines(a.quit)
	_ = a.StartInputUDP() // trackpad / game pad; the app still works if the port is busy
	if err := a.Disc.Start(); err != nil {
		ln.Close()
		return err
	}
	return nil
}

func (a *App) Stop() {
	if a.quit != nil {
		close(a.quit)
		a.quit = nil
	}
	if a.svc != nil {
		a.svc.StopAll()
	}
	a.Disc.Stop()
	if a.inputConn != nil {
		a.inputConn.Close()
	}
	if a.srv != nil {
		a.srv.Close()
	}
}

// ---------- server side ----------

func (a *App) Handler() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("/api/info", a.apiInfo)
	mux.HandleFunc("/api/pair/request", a.apiPairRequest)
	mux.HandleFunc("/api/pair/confirm", a.apiPairConfirm)
	mux.HandleFunc("/api/unpair", a.apiUnpair)
	mux.HandleFunc("/api/ping", a.apiPing)
	mux.HandleFunc("/api/shares", a.authed(a.apiShares))
	mux.HandleFunc("/api/list", a.authed(a.apiList))
	mux.HandleFunc("/api/file", a.authed(a.apiFile))
	mux.HandleFunc("/api/upload", a.authed(a.apiUpload))
	mux.HandleFunc("/api/sum", a.authed(a.apiSum))
	mux.HandleFunc("/api/board", a.authed(a.apiBoard))
	mux.HandleFunc("/ui/board", a.local(a.uiBoard))
	mux.HandleFunc("/ui/backup", a.local(a.uiBackup))
	mux.HandleFunc("/ui/routines", a.local(a.uiRoutines))
	mux.HandleFunc("/api/routines", a.authed(a.apiRoutines))
	mux.HandleFunc("/ui/library", a.local(a.uiLibrary))
	mux.HandleFunc("/ui/ask", a.local(a.uiAsk))
	mux.HandleFunc("/ui/savetext", a.local(a.uiSaveText))
	mux.HandleFunc("/ui/topdf", a.local(a.uiToPDF))
	mux.HandleFunc("/ui/photoaway", a.local(a.uiPhotoAway))
	mux.HandleFunc("/ui/media", a.localQuery(a.uiMedia))
	mux.HandleFunc("/ui/canvas", a.local(a.uiCanvas))
	mux.HandleFunc("/api/canvas", a.authed(a.apiCanvas))
	mux.HandleFunc("/ui/drop", a.local(a.uiDrop))
	mux.HandleFunc("/ui/room", a.local(a.uiRoom))
	mux.HandleFunc("/room", a.guestRoom(a.roomPage))
	mux.HandleFunc("/room/state", a.guestRoom(a.roomState))
	mux.HandleFunc("/room/do", a.guestRoom(a.roomDo))
	mux.HandleFunc("/room/media", a.guestRoom(a.roomMedia))
	mux.HandleFunc("/ui/channels", a.local(a.uiChannels))
	mux.HandleFunc("/ui/once", a.local(a.uiOnce))
	mux.HandleFunc("/ui/compress", a.local(a.uiCompress))
	mux.HandleFunc("/ui/linkget", a.local(a.uiLinkGet))
	mux.HandleFunc("/s/", a.linkGet)
	mux.HandleFunc("/drop/", a.linkDrop)
	mux.HandleFunc("/ui/svc", a.local(a.uiSvc))
	mux.HandleFunc("/api/ctl", a.authed(a.apiCtl))
	mux.HandleFunc("/api/screen", a.authed(a.apiScreen))
	mux.HandleFunc("/api/game/video", a.authed(a.apiGameVideo))
	mux.HandleFunc("/api/game/audio", a.authed(a.apiGameAudio))
	mux.HandleFunc("/ui/browse", a.local(a.uiBrowse))
	mux.HandleFunc("/ui/playurl", a.local(a.uiPlayURL))
	mux.HandleFunc("/ui/download", a.local(a.uiDownload))
	mux.HandleFunc("/ui/send", a.local(a.uiSend))
	mux.HandleFunc("/ui/forget", a.local(a.uiForget))
	mux.HandleFunc("/ui/share/add", a.local(a.uiShareAdd))
	mux.HandleFunc("/ui/share/remove", a.local(a.uiShareRemove))
	mux.HandleFunc("/ui/state", a.local(a.uiState))
	mux.HandleFunc("/ui/pair/start", a.local(a.uiPairStart))
	mux.HandleFunc("/ui/pair/confirm", a.local(a.uiPairConfirm))
	mux.HandleFunc("/ui/settings", a.local(a.uiSettings))
	mux.HandleFunc("/ui/ctl", a.local(a.uiCtl))
	mux.HandleFunc("/ui/screenurl", a.local(a.uiScreenURL))
	mux.HandleFunc("/ui/update", a.local(a.uiUpdate))
	mux.HandleFunc("/ui/speed", a.local(a.uiSpeed))
	mux.HandleFunc("/ui/ping", a.local(a.uiPing))
	mux.HandleFunc("/ui/transfer", a.local(a.uiTransfer))
	mux.HandleFunc("/ui/health", a.local(a.uiHealth))
	mux.HandleFunc("/ui/peerstyle", a.local(a.uiPeerStyle))
	mux.HandleFunc("/ui/peerlevel", a.local(a.uiPeerLevel))
	mux.HandleFunc("/ui/seclog", a.local(a.uiSecLog))
	mux.HandleFunc("/ui/panic", a.local(a.uiPanic))
	mux.HandleFunc("/ui/statement", a.local(a.uiStatement))
	mux.HandleFunc("/ui/junk", a.local(a.uiJunk))
	mux.HandleFunc("/ui/qr", a.local(a.uiQR))
	mux.HandleFunc("/ui/shot", a.local(a.uiShot))
	mux.HandleFunc("/ui/pins", a.local(a.uiPins))
	mux.HandleFunc("/ui/freemem", a.local(a.uiFreeMem))
	mux.HandleFunc("/ui/sendzip", a.local(a.uiSendZip))
	mux.HandleFunc("/ui/ctltest", a.local(a.uiCtlTest))
	mux.HandleFunc("/ui/autostart", a.local(a.uiAutostart))
	mux.HandleFunc("/", a.index)
	return mux
}

func writeJSON(w http.ResponseWriter, code int, v any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(code)
	_ = json.NewEncoder(w).Encode(v)
}

func readJSON(r *http.Request, v any) error {
	return json.NewDecoder(io.LimitReader(r.Body, 8192)).Decode(v)
}

func (a *App) apiInfo(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, 200, map[string]any{"id": a.Self.ID, "name": a.Self.Name, "type": a.Self.Type, "v": protoVer})
}

type pairReq struct {
	ID   string `json:"id"`
	Name string `json:"name"`
	Type string `json:"type"`
	Code string `json:"code"`
}

func newCode() string {
	// 6 random digits from crypto/rand
	b := make([]byte, 4)
	for {
		if _, err := randRead(b); err != nil {
			panic(err)
		}
		n := uint32(b[0])<<24 | uint32(b[1])<<16 | uint32(b[2])<<8 | uint32(b[3])
		if n < 4294000000 { // avoid modulo bias
			return fmt.Sprintf("%06d", n%1000000)
		}
	}
}

// Another device asks to pair: we create a code and show it on OUR screen.
func (a *App) apiPairRequest(w http.ResponseWriter, r *http.Request) {
	var q pairReq
	if !a.Active() {
		writeJSON(w, 503, map[string]any{"ok": false, "error": "switched off"})
		return
	}
	if r.Method != http.MethodPost || readJSON(r, &q) != nil || q.ID == "" {
		writeJSON(w, 400, map[string]any{"ok": false, "error": "bad request"})
		return
	}
	if !a.guard.Allow(remoteIP(r)) {
		a.Sec.Add("blocked", "Too many pairing requests from "+remoteIP(r))
		writeJSON(w, 429, map[string]any{"ok": false, "error": "too many requests"})
		return
	}
	a.pairMu.Lock()
	if a.pend != nil && time.Now().Before(a.pend.Expires) && a.pend.PeerID != q.ID {
		a.pairMu.Unlock()
		writeJSON(w, 409, map[string]any{"ok": false, "error": "busy"}) // another pairing is in progress
		return
	}
	a.pend = &pending{Code: newCode(), PeerID: q.ID, PeerName: q.Name, PeerType: q.Type, Expires: time.Now().Add(pairTTL)}
	a.pairMu.Unlock()
	writeJSON(w, 200, map[string]any{"ok": true})
}

// The other device sends back the code typed by the user.
func (a *App) apiPairConfirm(w http.ResponseWriter, r *http.Request) {
	var q pairReq
	if r.Method != http.MethodPost || readJSON(r, &q) != nil || q.ID == "" {
		writeJSON(w, 400, map[string]any{"ok": false, "error": "bad request"})
		return
	}
	ip := remoteIP(r)
	if a.guard.Blocked(ip) {
		writeJSON(w, 429, map[string]any{"ok": false, "error": "locked for a while"})
		return
	}
	a.pairMu.Lock()
	defer a.pairMu.Unlock()
	p := a.pend
	if p == nil || p.PeerID != q.ID || time.Now().After(p.Expires) {
		a.pend = nil
		writeJSON(w, 403, map[string]any{"ok": false, "error": "no active pairing"})
		return
	}
	p.Attempts++
	if p.Attempts > pairMaxAttempts {
		a.pend = nil
		a.guard.Lock(ip)
		a.Sec.Add("blocked", "Wrong pairing codes from "+ip+"; locked 10 minutes")
		writeJSON(w, 403, map[string]any{"ok": false, "error": "too many attempts"})
		return
	}
	if subtle.ConstantTimeCompare([]byte(p.Code), []byte(q.Code)) != 1 {
		if a.guard.Fail(ip) {
			a.Sec.Add("blocked", "Wrong pairing codes from "+ip+"; locked 10 minutes")
		}
		writeJSON(w, 403, map[string]any{"ok": false, "error": "wrong code"})
		return
	}
	token := randHex(32)
	if err := a.Cfg.AddPeer(Peer{ID: p.PeerID, Name: p.PeerName, Type: p.PeerType, Token: token}); err != nil {
		writeJSON(w, 500, map[string]any{"ok": false, "error": "cannot save"})
		return
	}
	a.Cfg.dropTwins(Peer{ID: p.PeerID, Name: p.PeerName, Type: p.PeerType})
	a.pend = nil
	a.Sec.Add("paired", p.PeerName+" paired")
	writeJSON(w, 200, map[string]any{"ok": true, "token": token, "id": a.Self.ID, "name": a.Self.Name, "type": a.Self.Type})
}

// Trusted devices can reconnect automatically with their saved token.
func (a *App) apiPing(w http.ResponseWriter, r *http.Request) {
	if !a.Cfg.CheckToken(r.Header.Get("X-Peer-Id"), r.Header.Get("X-Token")) {
		writeJSON(w, 401, map[string]any{"ok": false})
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true})
}

// PendingCode returns the code currently shown on screen (if any).
func (a *App) PendingCode() (code, from string, ok bool) {
	a.pairMu.Lock()
	defer a.pairMu.Unlock()
	if a.pend == nil || time.Now().After(a.pend.Expires) {
		return "", "", false
	}
	return a.pend.Code, a.pend.PeerName, true
}

// ---------- client side ----------

func (a *App) post(dev Device, path string, body any) (map[string]any, int, error) {
	data, _ := json.Marshal(body)
	url := "http://" + net.JoinHostPort(dev.IP, strconv.Itoa(dev.Port)) + path
	resp, err := a.client.Post(url, "application/json", bytes.NewReader(data))
	if err != nil {
		return nil, 0, err
	}
	defer resp.Body.Close()
	var out map[string]any
	_ = json.NewDecoder(io.LimitReader(resp.Body, 8192)).Decode(&out)
	return out, resp.StatusCode, nil
}

// RequestPair asks the other device to show a 6-digit code.
func (a *App) RequestPair(dev Device) error {
	_, code, err := a.post(dev, "/api/pair/request", pairReq{ID: a.Self.ID, Name: a.Self.Name, Type: a.Self.Type})
	if err != nil {
		return err
	}
	if code != 200 {
		return errors.New("device refused")
	}
	return nil
}

// ConfirmPair sends the typed code; on success both sides save the same token.
func (a *App) ConfirmPair(dev Device, code string) error {
	out, status, err := a.post(dev, "/api/pair/confirm", pairReq{ID: a.Self.ID, Name: a.Self.Name, Type: a.Self.Type, Code: code})
	if err != nil {
		return err
	}
	if status != 200 {
		msg, _ := out["error"].(string)
		if msg == "" {
			msg = "pairing failed"
		}
		return errors.New(msg)
	}
	token, _ := out["token"].(string)
	if token == "" {
		return errors.New("no token received")
	}
	if err := a.Cfg.AddPeer(Peer{ID: dev.ID, Name: dev.Name, Type: dev.Type, Token: token}); err != nil {
		return err
	}
	a.Cfg.dropTwins(Peer{ID: dev.ID, Name: dev.Name, Type: dev.Type})
	return nil
}
