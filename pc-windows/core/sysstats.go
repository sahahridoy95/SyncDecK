package core

import (
	"encoding/json"
	"os"
	"path/filepath"
	"sync"
	"time"
)

// SysInfo is a snapshot of this computer's health. Fields that the platform cannot report stay -1.
type SysInfo struct {
	CPU       int   `json:"cpu"`       // percent, -1 unknown
	RAMUsed   int   `json:"ramUsed"`   // percent, -1 unknown
	RAMTotal  int64 `json:"ramTotal"`  // bytes
	DiskFree  int64 `json:"diskFree"`  // bytes, -1 unknown
	DiskTotal int64 `json:"diskTotal"` // bytes
	UptimeSec int64 `json:"uptime"`    // computer uptime, -1 unknown
}

// Stats keeps small daily counters (bytes in/out, transfers) in a file next to the config.
type Stats struct {
	mu   sync.Mutex
	path string
	Days map[string]*DayStat `json:"days"`
	Fav  map[string]int      `json:"fav"` // per-device open counts
	boot time.Time
}

type DayStat struct {
	In    int64 `json:"in"`
	Out   int64 `json:"out"`
	Files int   `json:"files"`
	Ms    int64 `json:"ms"` // time spent actually transferring
}

func NewStats(path string) *Stats {
	s := &Stats{path: path, Days: map[string]*DayStat{}, Fav: map[string]int{}, boot: time.Now()}
	if b, err := os.ReadFile(path); err == nil {
		_ = json.Unmarshal(b, s)
		if s.Days == nil {
			s.Days = map[string]*DayStat{}
		}
		if s.Fav == nil {
			s.Fav = map[string]int{}
		}
	}
	return s
}

func dayKey(t time.Time) string { return t.Format("2006-01-02") }

func (s *Stats) today() *DayStat {
	k := dayKey(time.Now())
	d := s.Days[k]
	if d == nil {
		d = &DayStat{}
		s.Days[k] = d
		// keep 60 days only
		cut := dayKey(time.Now().AddDate(0, 0, -60))
		for key := range s.Days {
			if key < cut {
				delete(s.Days, key)
			}
		}
	}
	return d
}

// Record adds one finished transfer. dir is "up" (sent) or "down" (received).
func (s *Stats) Record(dir string, bytes int64, ms int64) {
	s.mu.Lock()
	d := s.today()
	if dir == "up" {
		d.Out += bytes
	} else {
		d.In += bytes
	}
	d.Files++
	d.Ms += ms
	s.mu.Unlock()
	s.save()
}

func (s *Stats) Open(id string) {
	s.mu.Lock()
	s.Fav[id]++
	s.mu.Unlock()
	s.save()
}

func (s *Stats) save() {
	s.mu.Lock()
	b, _ := json.Marshal(s)
	p := s.path
	s.mu.Unlock()
	if p == "" {
		return
	}
	_ = os.MkdirAll(filepath.Dir(p), 0o700)
	tmp := p + ".tmp"
	if os.WriteFile(tmp, b, 0o600) == nil {
		_ = os.Rename(tmp, p)
	}
}

// DayCopy returns a copy of the daily totals.
func (s *Stats) DayCopy() map[string]DayStat {
	s.mu.Lock()
	defer s.mu.Unlock()
	out := make(map[string]DayStat, len(s.Days))
	for k, v := range s.Days {
		out[k] = *v
	}
	return out
}

// Summary returns the last 7 days, today's totals, average speed and favourites for the dashboard.
func (s *Stats) Summary() map[string]any {
	s.mu.Lock()
	defer s.mu.Unlock()
	week := make([]map[string]any, 0, 7)
	var tIn, tOut int64
	var ms, bytes, wIn, wOut int64
	var wFiles int
	busiest, busiestN := "", int64(0)
	for i := 6; i >= 0; i-- {
		t := time.Now().AddDate(0, 0, -i)
		d := s.Days[dayKey(t)]
		if d == nil {
			d = &DayStat{}
		}
		week = append(week, map[string]any{"day": t.Format("Mon"), "in": d.In, "out": d.Out})
		wIn += d.In
		wOut += d.Out
		wFiles += d.Files
		if d.In+d.Out > busiestN {
			busiestN, busiest = d.In+d.Out, t.Format("Monday")
		}
		ms += d.Ms
		bytes += d.In + d.Out
		if i == 0 {
			tIn, tOut = d.In, d.Out
		}
	}
	var avg int64
	if ms > 0 {
		avg = bytes * 1000 / ms
	}
	return map[string]any{
		"week": week, "todayIn": tIn, "todayOut": tOut, "avgSpeed": avg,
		"weekIn": wIn, "weekOut": wOut, "weekFiles": wFiles, "busiest": busiest, "fav": s.Fav, "uptime": int64(time.Since(s.boot).Seconds()),
	}
}
