package core

import (
	"net/http"
	"os"
	"path/filepath"
	"time"
)

func (a *App) uiPeerStyle(w http.ResponseWriter, r *http.Request) {
	var q struct{ ID, Nick, Color string }
	if readJSON(r, &q) != nil {
		writeJSON(w, 400, map[string]any{"ok": false})
		return
	}
	writeJSON(w, 200, map[string]any{"ok": a.Cfg.SetPeerStyle(q.ID, q.Nick, q.Color)})
}

type junkFile struct {
	Path string `json:"path"`
	Size int64  `json:"size"`
}

// scanJunk lists files directly inside dir that nobody touched for [age]. Folders are never touched.
func scanJunk(dir string, age time.Duration) ([]junkFile, int64) {
	var out []junkFile
	var total int64
	ents, err := os.ReadDir(dir)
	if err != nil {
		return nil, 0
	}
	for _, e := range ents {
		if e.IsDir() || e.Type()&os.ModeSymlink != 0 {
			continue
		}
		fi, err := e.Info()
		if err != nil || time.Since(fi.ModTime()) < age {
			continue
		}
		out = append(out, junkFile{filepath.Join(dir, e.Name()), fi.Size()})
		total += fi.Size()
	}
	return out, total
}

// uiJunk scans (GET) or cleans (POST) old temporary files. Only files older than two days, only
// in the temp folder, and the user always sees the size before anything is deleted.
func (a *App) uiJunk(w http.ResponseWriter, r *http.Request) {
	files, total := scanJunk(os.TempDir(), 48*time.Hour)
	if r.Method != http.MethodPost {
		writeJSON(w, 200, map[string]any{"count": len(files), "bytes": total})
		return
	}
	var freed int64
	n := 0
	for _, f := range files {
		if os.Remove(f.Path) == nil {
			freed += f.Size
			n++
		}
	}
	writeJSON(w, 200, map[string]any{"ok": true, "deleted": n, "freed": freed})
}

// uiCtlTest measures how long a control message takes to reach a device and come back,
// and what that device can do. This is the "input lag" the user feels with the remote.
func (a *App) uiCtlTest(w http.ResponseWriter, r *http.Request) {
	var q struct{ ID string }
	if readJSON(r, &q) != nil {
		writeJSON(w, 400, map[string]any{"ok": false})
		return
	}
	dev, ok := a.onlineDevice(q.ID)
	if !ok {
		writeJSON(w, 404, map[string]any{"ok": false, "error": "device is offline"})
		return
	}
	var ms []int64
	var last map[string]any
	for i := 0; i < 5; i++ {
		t0 := time.Now()
		res, err := a.postCtl(dev, map[string]any{"a": "state"})
		if err != nil {
			writeJSON(w, 502, map[string]any{"ok": false, "error": "the device did not answer: " + err.Error()})
			return
		}
		ms = append(ms, time.Since(t0).Milliseconds())
		last = res
	}
	var sum, mx int64
	for _, m := range ms {
		sum += m
		if m > mx {
			mx = m
		}
	}
	writeJSON(w, 200, map[string]any{"ok": true, "avg": sum / int64(len(ms)), "max": mx, "state": last})
}
