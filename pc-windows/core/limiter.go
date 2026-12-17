package core

import (
	"io"
	"net/http"
	"sync"
	"time"
)

const autoMBps = 20 // "Safe / Auto": leaves plenty of room on a normal home router

// Limiter is one shared speed cap for every transfer and stream on this PC.
type Limiter struct {
	mu     sync.Mutex
	bps    float64 // 0 = unlimited
	tokens float64
	last   time.Time
}

func (l *Limiter) SetMBps(m int) {
	l.mu.Lock()
	l.bps = float64(m) * 1024 * 1024
	l.mu.Unlock()
}

func (l *Limiter) Wait(n int) {
	l.mu.Lock()
	if l.bps <= 0 {
		l.mu.Unlock()
		return
	}
	now := time.Now()
	if !l.last.IsZero() {
		l.tokens += now.Sub(l.last).Seconds() * l.bps
	}
	l.last = now
	burst := l.bps / 4
	if burst < 65536 {
		burst = 65536
	}
	if l.tokens > burst {
		l.tokens = burst
	}
	l.tokens -= float64(n)
	var d time.Duration
	if l.tokens < 0 {
		d = time.Duration(-l.tokens / l.bps * float64(time.Second))
	}
	l.mu.Unlock()
	if d > 0 {
		time.Sleep(d)
	}
}

func (a *App) applyCap() {
	switch a.Cfg.GetSpeedCap() {
	case "10":
		a.Lim.SetMBps(10)
	case "25":
		a.Lim.SetMBps(25)
	case "unlimited":
		a.Lim.SetMBps(0)
	default:
		a.Lim.SetMBps(autoMBps)
	}
}

const chunk = 64 * 1024

// throttledWriter slows what we send. It deliberately hides io.ReaderFrom so copies go through Write.
type throttledWriter struct {
	w   http.ResponseWriter
	lim *Limiter
}

func (t *throttledWriter) Header() http.Header  { return t.w.Header() }
func (t *throttledWriter) WriteHeader(code int) { t.w.WriteHeader(code) }
func (t *throttledWriter) Write(p []byte) (int, error) {
	total := 0
	for len(p) > 0 {
		n := len(p)
		if n > chunk {
			n = chunk
		}
		t.lim.Wait(n)
		m, err := t.w.Write(p[:n])
		total += m
		if err != nil {
			return total, err
		}
		p = p[n:]
	}
	return total, nil
}

// throttledReader slows what we receive (TCP back-pressure then slows the sender too).
type throttledReader struct {
	r   io.Reader
	lim *Limiter
	cb  func(n int)
	// gate, when set, is checked before every chunk (pause / cancel).
	gate func() error
}

func (t *throttledReader) Read(p []byte) (int, error) {
	if t.gate != nil {
		if err := t.gate(); err != nil {
			return 0, err
		}
	}
	if len(p) > chunk {
		p = p[:chunk]
	}
	n, err := t.r.Read(p)
	if n > 0 {
		t.lim.Wait(n)
		if t.cb != nil {
			t.cb(n)
		}
	}
	return n, err
}
