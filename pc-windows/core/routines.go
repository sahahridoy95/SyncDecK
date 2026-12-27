package core

import (
	"encoding/json"
	"errors"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"
)

// Routines: one small engine behind macro buttons, timed actions, "when a device
// comes home" actions and low-disk warnings.

type Step struct {
	Do  string `json:"do"`            // notify | link | ring | media | sleep | screenoff | backup | panic
	Dev string `json:"dev,omitempty"` // target device, empty for this PC
	Arg string `json:"arg,omitempty"`
}

type Routine struct {
	ID    string `json:"id"`
	Name  string `json:"name"`
	When  string `json:"when"` // "" (button only) | time | arrive | disk
	Arg   string `json:"arg"`  // "07:30", a device id, or free space in GB
	Steps []Step `json:"steps"`
}

type routineBox struct {
	mu   sync.Mutex
	path string
	list []Routine
}

func (b *routineBox) load() {
	if d, err := os.ReadFile(b.path); b.path != "" && err == nil {
		_ = json.Unmarshal(d, &b.list)
	}
}

func (b *routineBox) all() []Routine {
	b.mu.Lock()
	defer b.mu.Unlock()
	return append([]Routine{}, b.list...)
}

func validStep(s Step) bool {
	switch s.Do {
	case "notify", "ring":
		return s.Dev != ""
	case "link":
		return s.Dev != "" && safeURL(s.Arg)
	case "media", "sleep", "screenoff":
		return true
	case "backup", "panic":
		return s.Dev == ""
	}
	return false
}

func (b *routineBox) put(r Routine, del string) error {
	b.mu.Lock()
	defer b.mu.Unlock()
	if del != "" {
		for i := range b.list {
			if b.list[i].ID == del {
				b.list = append(b.list[:i], b.list[i+1:]...)
				break
			}
		}
	} else {
		r.Name = strings.TrimSpace(r.Name)
		if r.Name == "" || len(r.Name) > 60 || len(r.Steps) == 0 || len(r.Steps) > 10 || len(b.list) >= 50 {
			return errors.New("give the routine a name and at least one step")
		}
		if r.When != "" && r.When != "time" && r.When != "arrive" && r.When != "disk" {
			return errors.New("unknown trigger")
		}
		for _, s := range r.Steps {
			if !validStep(s) {
				return errors.New("a step is not complete")
			}
		}
		r.ID = randHex(6)
		b.list = append(b.list, r)
	}
	if d, err := json.Marshal(b.list); err == nil && b.path != "" {
		_ = os.WriteFile(b.path, d, 0o600)
	}
	return nil
}

// stepCtl turns a step into the control message sent to a device.
func stepCtl(s Step) map[string]any {
	switch s.Do {
	case "notify":
		return map[string]any{"a": "notify", "s": s.Arg}
	case "ring":
		return map[string]any{"a": "ring"}
	case "link":
		return map[string]any{"a": "open.url", "s": s.Arg}
	case "media":
		return map[string]any{"a": "media", "k": "playpause"}
	case "sleep":
		return map[string]any{"a": "power", "k": "sleep"}
	case "screenoff":
		return map[string]any{"a": "power", "k": "screenoff"}
	}
	return nil
}

func (a *App) runRoutine(r Routine) {
	for _, s := range r.Steps {
		switch {
		case s.Do == "backup":
			_ = a.runBackup()
		case s.Do == "panic":
			a.Panic()
		case s.Dev != "":
			if d, ok := a.onlineDevice(s.Dev); ok && a.Cfg.IsPaired(s.Dev) {
				_, _ = a.postCtl(d, stepCtl(s))
			}
		case s.Do == "media":
			osMedia("playpause")
		case s.Do == "sleep":
			a.SetSleepTimer(1, "sleep") // waits for running transfers
		case s.Do == "screenoff":
			osPower("screenoff")
		}
	}
}

func (a *App) runRoutineID(id string) bool {
	for _, r := range a.routines.all() {
		if r.ID == id {
			a.Sec.Add("routine", "Ran "+r.Name)
			go a.runRoutine(r)
			return true
		}
	}
	return false
}

// due decides whether an automatic routine should start now. state remembers what already happened.
func due(r Routine, now time.Time, online func(string) bool, freeGB float64, state map[string]string) bool {
	switch r.When {
	case "time":
		day := now.Format("2006-01-02")
		if now.Format("15:04") == r.Arg && state[r.ID] != day {
			state[r.ID] = day
			return true
		}
	case "arrive":
		was, on := state[r.ID], "off"
		if online(r.Arg) {
			on = "on"
		}
		state[r.ID] = on
		return was == "off" && on == "on" // not on the first look after start
	case "disk":
		var min float64
		for _, c := range r.Arg {
			if c >= '0' && c <= '9' {
				min = min*10 + float64(c-'0')
			}
		}
		low := "ok"
		if freeGB >= 0 && freeGB < min {
			low = "low"
		}
		was := state[r.ID]
		state[r.ID] = low
		return low == "low" && was != "low"
	}
	return false
}

func (a *App) watchRoutines(stop <-chan struct{}) {
	t := time.NewTicker(15 * time.Second)
	defer t.Stop()
	state := map[string]string{}
	for {
		select {
		case <-stop:
			return
		case <-t.C:
			list := a.routines.all()
			if !a.Active() || len(list) == 0 {
				continue
			}
			free := -1.0
			if f := ReadSysInfo().DiskFree; f >= 0 {
				free = float64(f) / (1 << 30)
			}
			on := func(id string) bool { _, ok := a.onlineDevice(id); return ok }
			for _, r := range list {
				if due(r, time.Now(), on, free, state) {
					a.runRoutineID(r.ID)
				}
			}
		}
	}
}

func routinePath(cfg *Config) string {
	if cfg.path == "" {
		return ""
	}
	return filepath.Join(filepath.Dir(cfg.path), "syncdeck-routines.json")
}

// uiRoutines lets the PC make, remove and run routines.
func (a *App) uiRoutines(w http.ResponseWriter, r *http.Request) {
	if r.Method == http.MethodPost {
		var q struct {
			Add *Routine `json:"add"`
			Del string   `json:"del"`
			Run string   `json:"run"`
		}
		if readJSON(r, &q) != nil {
			writeJSON(w, 400, map[string]any{"ok": false})
			return
		}
		var err error
		switch {
		case q.Add != nil:
			err = a.routines.put(*q.Add, "")
		case q.Del != "":
			err = a.routines.put(Routine{}, q.Del)
		case q.Run != "":
			if !a.runRoutineID(q.Run) {
				err = errors.New("unknown routine")
			}
		}
		if err != nil {
			writeJSON(w, 400, map[string]any{"ok": false, "error": err.Error()})
			return
		}
	}
	writeJSON(w, 200, map[string]any{"ok": true, "routines": a.routines.all()})
}

// apiRoutines lets a fully trusted device see the routine buttons and press them.
func (a *App) apiRoutines(w http.ResponseWriter, r *http.Request) {
	if r.Method == http.MethodPost {
		var q struct{ Run string }
		if readJSON(r, &q) != nil || !a.runRoutineID(q.Run) {
			writeJSON(w, 400, map[string]any{"ok": false, "error": "unknown routine"})
			return
		}
	}
	items := []map[string]string{}
	for _, x := range a.routines.all() {
		items = append(items, map[string]string{"id": x.ID, "name": x.Name})
	}
	writeJSON(w, 200, map[string]any{"ok": true, "items": items})
}
