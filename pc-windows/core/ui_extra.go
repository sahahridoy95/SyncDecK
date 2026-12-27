package core

import (
	"archive/zip"
	"bytes"
	"context"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"runtime"
	"runtime/debug"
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

func (a *App) uiPeerLevel(w http.ResponseWriter, r *http.Request) {
	var q struct{ ID, Level string }
	if readJSON(r, &q) != nil {
		writeJSON(w, 400, map[string]any{"ok": false})
		return
	}
	ok := a.Cfg.SetPeerLevel(q.ID, q.Level)
	if ok {
		a.Sec.Add("access", a.peerLabel(q.ID)+" access set to "+q.Level)
	}
	writeJSON(w, 200, map[string]any{"ok": ok})
}

func (a *App) uiSecLog(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, 200, map[string]any{"ok": true, "events": a.Sec.List()})
}

// Panic takes back control rights from every paired device, stops the sharing services and cancels all links.
func (a *App) Panic() {
	for _, id := range a.Cfg.PeerIDs() {
		a.Cfg.SetPeerLevel(id, LevelView)
	}
	if a.svc != nil {
		a.svc.StopAll()
	}
	a.room.stop()
	a.linkMu.Lock()
	a.links = nil
	a.linkMu.Unlock()
	a.Sec.Add("panic", "Panic lock: all devices set to View only, sharing and links stopped")
}

func (a *App) uiPanic(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeJSON(w, 405, map[string]any{"ok": false})
		return
	}
	a.Panic()
	writeJSON(w, 200, map[string]any{"ok": true})
}

func (a *App) uiStatement(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, 200, map[string]any{"ok": true, "days": a.Stats.DayCopy()})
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

func (a *App) uiQR(w http.ResponseWriter, r *http.Request) {
	svg, err := QRSVG(r.URL.Query().Get("t"))
	if err != nil {
		writeJSON(w, 400, map[string]any{"ok": false, "error": err.Error()})
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true, "svg": svg})
}

// uiPins lists (GET), adds, removes or sends pinned clipboard texts.
func (a *App) uiPins(w http.ResponseWriter, r *http.Request) {
	if r.Method == http.MethodPost {
		var q struct {
			Add  string `json:"add"`
			Del  *int   `json:"del"`
			Send *struct {
				ID   string `json:"id"`
				Text string `json:"text"`
			} `json:"send"`
		}
		if readJSON(r, &q) != nil {
			writeJSON(w, 400, map[string]any{"ok": false})
			return
		}
		switch {
		case q.Add != "":
			a.Cfg.AddPin(q.Add)
		case q.Del != nil:
			a.Cfg.DelPin(*q.Del)
		case q.Send != nil:
			dev, ok := a.onlineDevice(q.Send.ID)
			if !ok {
				writeJSON(w, 404, map[string]any{"ok": false, "error": "device is offline"})
				return
			}
			if _, err := a.postCtl(dev, map[string]any{"a": "clip.set", "s": q.Send.Text}); err != nil {
				writeJSON(w, 502, map[string]any{"ok": false, "error": err.Error()})
				return
			}
		}
	}
	writeJSON(w, 200, map[string]any{"ok": true, "pins": a.Cfg.PinList()})
}

// uiFreeMem returns memory this app no longer needs to Windows. It never touches other programs.
func (a *App) uiFreeMem(w http.ResponseWriter, r *http.Request) {
	var m1, m2 runtime.MemStats
	runtime.ReadMemStats(&m1)
	debug.FreeOSMemory()
	runtime.ReadMemStats(&m2)
	freed := int64(m1.HeapSys) - int64(m2.HeapSys)
	if freed < 0 {
		freed = 0
	}
	writeJSON(w, 200, map[string]any{"ok": true, "freed": freed, "inUse": m2.HeapAlloc})
}

// zipFolder packs a folder into one .zip in the temp folder (symlinks are skipped).
func zipFolder(dir string) (string, error) {
	out := filepath.Join(os.TempDir(), filepath.Base(dir)+".zip")
	if err := zipTo(dir, out, ""); err != nil {
		return "", err
	}
	return out, nil
}

// zipTo writes dir into the zip file out, leaving out the folder skip.
func zipTo(dir, out, skip string) error {
	f, err := os.Create(out)
	if err != nil {
		return err
	}
	zw := zip.NewWriter(f)
	err = filepath.Walk(dir, func(p string, fi os.FileInfo, e error) error {
		if e != nil {
			return nil
		}
		if fi.IsDir() {
			if skip != "" && filepath.Clean(p) == filepath.Clean(skip) {
				return filepath.SkipDir
			}
			return nil
		}
		if !fi.Mode().IsRegular() || p == out {
			return nil
		}
		rel, _ := filepath.Rel(dir, p)
		src, e := os.Open(p)
		if e != nil {
			return nil // a file another program has locked is left out
		}
		defer src.Close()
		w, e := zw.Create(filepath.ToSlash(rel))
		if e != nil {
			return e
		}
		_, e = io.Copy(w, src)
		return e
	})
	if cerr := zw.Close(); err == nil {
		err = cerr
	}
	if cerr := f.Close(); err == nil {
		err = cerr
	}
	if err != nil {
		os.Remove(out)
	}
	return err
}

// uiSendZip lets the user pick a folder, packs it into one smaller file and sends that.
func (a *App) uiSendZip(w http.ResponseWriter, r *http.Request) {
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
	dir, err := PickFolder()
	if err != nil {
		writeJSON(w, 500, map[string]any{"ok": false, "error": err.Error()})
		return
	}
	if dir == "" {
		writeJSON(w, 200, map[string]any{"ok": true, "cancelled": true})
		return
	}
	zp, err := zipFolder(dir)
	if err != nil {
		writeJSON(w, 500, map[string]any{"ok": false, "error": err.Error()})
		return
	}
	if err := a.Send(dev, zp); err != nil {
		writeJSON(w, 500, map[string]any{"ok": false, "error": err.Error()})
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true})
}

// firstJPEG finds the first complete picture inside a motion-JPEG stream.
func firstJPEG(b []byte) []byte {
	start := bytes.Index(b, []byte{0xFF, 0xD8})
	if start < 0 {
		return nil
	}
	end := bytes.Index(b[start+2:], []byte{0xFF, 0xD9})
	if end < 0 {
		return nil
	}
	return b[start : start+2+end+2]
}

// uiShot saves one picture from the other device's shared screen into Downloads\SyncDecK.
func (a *App) uiShot(w http.ResponseWriter, r *http.Request) {
	dev, ok := a.onlineDevice(r.URL.Query().Get("id"))
	if !ok {
		writeJSON(w, 404, map[string]any{"ok": false, "error": "device is offline"})
		return
	}
	req, err := a.authReq("GET", devURL(dev, "/api/screen", nil), nil, dev)
	if err != nil {
		writeJSON(w, 500, map[string]any{"ok": false, "error": err.Error()})
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 8*time.Second)
	defer cancel()
	resp, err := a.stream.Do(req.WithContext(ctx))
	if err != nil {
		writeJSON(w, 502, map[string]any{"ok": false, "error": "the device is not sharing its screen"})
		return
	}
	defer resp.Body.Close()
	buf := make([]byte, 0, 1<<20)
	tmp := make([]byte, 32<<10)
	var jpg []byte
	for len(buf) < 8<<20 && jpg == nil {
		n, e := resp.Body.Read(tmp)
		buf = append(buf, tmp[:n]...)
		jpg = firstJPEG(buf)
		if e != nil {
			break
		}
	}
	if jpg == nil {
		writeJSON(w, 502, map[string]any{"ok": false, "error": "no picture received"})
		return
	}
	name := "Screenshot-" + time.Now().Format("20060102-150405") + ".jpg"
	if err := os.WriteFile(filepath.Join(downloadDir(), name), jpg, 0o644); err != nil {
		writeJSON(w, 500, map[string]any{"ok": false, "error": err.Error()})
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true, "name": name})
}
