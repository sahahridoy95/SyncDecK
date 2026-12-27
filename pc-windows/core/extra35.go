package core

import (
	"context"
	"errors"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"
)

// pushDue shows each due reminder once on every paired device that is online.
func (a *App) pushDue(sent map[string]bool, now time.Time, send func(Device, string)) {
	for _, it := range a.Board.Due(now) {
		// a reminder that was already old when the app started is not repeated on the devices
		if sent[it.ID] || now.Unix()-it.At > 3600 {
			continue
		}
		sent[it.ID] = true
		for _, id := range a.Cfg.PeerIDs() {
			if d, ok := a.onlineDevice(id); ok {
				send(d, "Reminder: "+it.Text)
			}
		}
	}
}

func (a *App) watchReminders(stop <-chan struct{}) {
	t := time.NewTicker(20 * time.Second)
	defer t.Stop()
	sent := map[string]bool{}
	for {
		select {
		case <-stop:
			return
		case <-t.C:
			if a.Active() {
				a.pushDue(sent, time.Now(), func(d Device, s string) {
					go func() { _, _ = a.postCtl(d, map[string]any{"a": "notify", "s": s}) }()
				})
			}
		}
	}
}

var compressing sync.Mutex

func compressArgs(in, out string) []string {
	return []string{"-nostdin", "-hide_banner", "-loglevel", "error", "-protocol_whitelist", "file,crypto,data",
		"-i", in, "-vf", "scale='min(1280,iw)':-2", "-c:v", "libx264", "-preset", "veryfast", "-crf", "28",
		"-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "128k", "-movflags", "+faststart", "-y", out}
}

// uiCompress makes a smaller copy of a video the user picks. The original stays as it is.
func (a *App) uiCompress(w http.ResponseWriter, r *http.Request) {
	fail := func(code int, err error) { writeJSON(w, code, map[string]any{"ok": false, "error": err.Error()}) }
	if r.Method != http.MethodPost {
		fail(405, errors.New("bad request"))
		return
	}
	if ready, _, _, _ := EngineStatus(); !ready {
		EnsureEngine()
		fail(503, errors.New("the video engine is being downloaded; try again in a few minutes"))
		return
	}
	if !compressing.TryLock() {
		fail(409, errors.New("another video is being made smaller"))
		return
	}
	defer compressing.Unlock()
	var q struct{ Share, Path string }
	_ = readJSON(r, &q)
	var in string
	var err error
	if q.Path != "" { // a file already in a shared folder
		in, err = a.Cfg.resolve(q.Share, q.Path)
	} else {
		in, err = PickFile()
	}
	if err != nil {
		fail(500, err)
		return
	}
	if in == "" {
		writeJSON(w, 200, map[string]any{"ok": true, "cancelled": true})
		return
	}
	base := strings.TrimSuffix(filepath.Base(in), filepath.Ext(in))
	out := uniquePath(downloadDir(), base+"-small.mp4")
	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Hour)
	defer cancel()
	cmd := newCmd(ctx, engineExe(), compressArgs(in, out))
	if msg, err := cmd.CombinedOutput(); err != nil {
		os.Remove(out)
		if len(msg) > 200 {
			msg = msg[len(msg)-200:]
		}
		fail(500, errors.New("could not convert this file: "+strings.TrimSpace(string(msg))))
		return
	}
	var before, after int64
	if fi, e := os.Stat(in); e == nil {
		before = fi.Size()
	}
	if fi, e := os.Stat(out); e == nil {
		after = fi.Size()
	}
	writeJSON(w, 200, map[string]any{"ok": true, "name": filepath.Base(out), "before": before, "after": after})
}
