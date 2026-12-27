package core

import (
	"net"
	"net/http"
	"strconv"
	"sync"
	"time"
)

// uiPing times a plain connection to every device in sight, in milliseconds (-1: no answer).
func (a *App) uiPing(w http.ResponseWriter, r *http.Request) {
	var mu sync.Mutex
	var wg sync.WaitGroup
	ms := map[string]int{}
	for _, d := range a.Disc.Online() {
		wg.Add(1)
		go func(d Device) {
			defer wg.Done()
			start, t := time.Now(), -1
			if c, err := net.DialTimeout("tcp", net.JoinHostPort(d.IP, strconv.Itoa(d.Port)), time.Second); err == nil {
				t = int(time.Since(start).Milliseconds())
				_ = c.Close()
			}
			mu.Lock()
			ms[d.ID] = t
			mu.Unlock()
		}(d)
	}
	wg.Wait()
	writeJSON(w, 200, map[string]any{"ok": true, "ms": ms})
}
