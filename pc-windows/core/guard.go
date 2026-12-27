package core

import (
	"net"
	"net/http"
	"strings"
	"sync"
	"time"
)

// pairGuard stops one device on the Wi-Fi from spamming pairing requests or guessing the code.
type pairGuard struct {
	mu    sync.Mutex
	hits  map[string][]time.Time
	fails map[string]int
	block map[string]time.Time
}

const (
	pairReqPerMin = 4
	pairMaxFails  = 8
	pairBlockFor  = 10 * time.Minute
)

func newPairGuard() *pairGuard {
	return &pairGuard{hits: map[string][]time.Time{}, fails: map[string]int{}, block: map[string]time.Time{}}
}

// Allow says whether this address may ask for a new pairing code now.
func (g *pairGuard) Allow(ip string) bool {
	g.mu.Lock()
	defer g.mu.Unlock()
	now := time.Now()
	if until, ok := g.block[ip]; ok {
		if now.Before(until) {
			return false
		}
		delete(g.block, ip)
		delete(g.fails, ip)
	}
	keep := g.hits[ip][:0]
	for _, t := range g.hits[ip] {
		if now.Sub(t) < time.Minute {
			keep = append(keep, t)
		}
	}
	if len(keep) >= pairReqPerMin {
		g.hits[ip] = keep
		return false
	}
	g.hits[ip] = append(keep, now)
	return true
}

// Blocked says whether this address is locked out.
func (g *pairGuard) Blocked(ip string) bool {
	g.mu.Lock()
	defer g.mu.Unlock()
	until, ok := g.block[ip]
	return ok && time.Now().Before(until)
}

// Fail counts a wrong code; too many locks the address out for a while. Returns true when it just got locked.
func (g *pairGuard) Fail(ip string) bool {
	g.mu.Lock()
	defer g.mu.Unlock()
	g.fails[ip]++
	if g.fails[ip] >= pairMaxFails {
		g.block[ip] = time.Now().Add(pairBlockFor)
		return true
	}
	return false
}

// Lock blocks an address right away.
func (g *pairGuard) Lock(ip string) {
	g.mu.Lock()
	g.block[ip] = time.Now().Add(pairBlockFor)
	g.mu.Unlock()
}

func remoteIP(r *http.Request) string {
	h, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		return r.RemoteAddr
	}
	return h
}

// SecEvent is one line of the security log.
type SecEvent struct {
	At   int64  `json:"at"`
	Kind string `json:"kind"`
	Note string `json:"note"`
}

// SecLog keeps the last security events (blocked pairing, denied access) in memory only.
type SecLog struct {
	mu sync.Mutex
	ev []SecEvent
}

func (s *SecLog) Add(kind, note string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.ev = append(s.ev, SecEvent{At: time.Now().Unix(), Kind: kind, Note: note})
	if len(s.ev) > 40 {
		s.ev = s.ev[len(s.ev)-40:]
	}
}

// List returns the newest events first.
func (s *SecLog) List() []SecEvent {
	s.mu.Lock()
	defer s.mu.Unlock()
	out := make([]SecEvent, len(s.ev))
	for i, e := range s.ev {
		out[len(s.ev)-1-i] = e
	}
	return out
}

// Access levels a paired device can have on this one.
const (
	LevelAll   = "all"   // files and full control
	LevelFiles = "files" // browse, download and upload files only
	LevelView  = "view"  // browse and download only
)

func levelRank(l string) int {
	switch l {
	case LevelView:
		return 1
	case LevelFiles:
		return 2
	}
	return 3
}

// needRank is the lowest level that may call a path.
func needRank(path string) int {
	switch {
	case path == "/api/ctl" || path == "/api/routines" || path == "/api/screen" || strings.HasPrefix(path, "/api/game/"):
		return 3
	case path == "/api/upload":
		return 2
	}
	return 1
}

// loginGuard locks out an address that keeps guessing the FTP or WebDAV password.
var loginGuard = newPairGuard()

func hostOf(addr string) string {
	h, _, err := net.SplitHostPort(addr)
	if err != nil {
		return addr
	}
	return h
}
