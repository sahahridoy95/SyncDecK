package core

import (
	"net/http"
	"strconv"
	"time"
)

// apiAudio streams what this PC is playing as raw 16-bit stereo PCM, for someone watching its screen.
func (a *App) apiAudio(w http.ResponseWriter, r *http.Request) {
	rate, read, stop, err := openLoopback()
	if err != nil {
		writeJSON(w, 501, map[string]any{"ok": false, "error": err.Error()})
		return
	}
	defer stop()
	// the dashboard of a paired PC reads this from its own page; the token in the link is still required
	w.Header().Set("Access-Control-Allow-Origin", "*")
	w.Header().Set("Access-Control-Expose-Headers", "X-Audio-Rate")
	w.Header().Set("X-Audio-Rate", strconv.Itoa(rate))
	w.Header().Set("Content-Type", "application/octet-stream")
	w.Header().Set("Cache-Control", "no-store")
	fl, _ := w.(http.Flusher)
	if fl != nil {
		fl.Flush()
	}
	tk := time.NewTicker(20 * time.Millisecond)
	defer tk.Stop()
	for {
		select {
		case <-r.Context().Done():
			return
		case <-tk.C:
		}
		b, err := read()
		if err != nil {
			return
		}
		if len(b) == 0 {
			continue
		}
		if _, err := w.Write(b); err != nil {
			return
		}
		if fl != nil {
			fl.Flush()
		}
	}
}
