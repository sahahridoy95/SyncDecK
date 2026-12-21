package core

import (
	"net/url"
	"strings"
	"sync"
	"time"
)

// powerFn is replaced in tests so nothing really sleeps.
var powerFn = osPower

// sleepTimer puts this PC to sleep (or shuts it down) after some minutes, but waits while a transfer is running.
type sleepTimer struct {
	mu sync.Mutex
	t  *time.Timer
	at int64
}

const sleepMaxWait = 60 * time.Minute

// SetSleepTimer starts (minutes > 0) or cancels (minutes <= 0) the timer. It returns when it will fire (unix seconds) or 0.
func (a *App) SetSleepTimer(minutes int, action string) int64 {
	s := &a.sleep
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.t != nil {
		s.t.Stop()
		s.t = nil
		s.at = 0
	}
	if minutes <= 0 {
		return 0
	}
	if minutes > 24*60 {
		minutes = 24 * 60
	}
	if action != "shutdown" {
		action = "sleep"
	}
	s.at = time.Now().Add(time.Duration(minutes) * time.Minute).Unix()
	a.armSleep(time.Duration(minutes)*time.Minute, action, time.Now().Add(sleepMaxWait+time.Duration(minutes)*time.Minute))
	return s.at
}

// armSleep must be called with the lock held.
func (a *App) armSleep(d time.Duration, action string, giveUp time.Time) {
	s := &a.sleep
	s.t = time.AfterFunc(d, func() {
		s.mu.Lock()
		defer s.mu.Unlock()
		if s.t == nil {
			return
		}
		if a.transferRunning() && time.Now().Before(giveUp) {
			a.armSleep(time.Minute, action, giveUp)
			return
		}
		s.t, s.at = nil, 0
		a.Sec.Add("timer", "Sleep timer fired: "+action)
		powerFn(action)
	})
}

func (a *App) transferRunning() bool {
	for _, t := range a.Tr.List() {
		if t.Status == "active" {
			return true
		}
	}
	return false
}

// safeURL allows only plain web addresses to be opened on this device.
func safeURL(s string) bool {
	if len(s) == 0 || len(s) > 2000 || strings.ContainsAny(s, " \t\r\n\x00") {
		return false
	}
	u, err := url.Parse(s)
	if err != nil || u.Host == "" {
		return false
	}
	return u.Scheme == "http" || u.Scheme == "https"
}
