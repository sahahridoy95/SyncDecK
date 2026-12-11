package core

import (
	"context"
	"fmt"
	"io"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strconv"
	"sync"
	"time"
)

// Game streaming: the PC keeps running the game; its screen is encoded to H.264 by the ffmpeg that the
// installer puts next to SyncDecK.exe, and sent to the phone or TV, which decodes it in hardware.
// Controls come back over the normal input channel.

var (
	gameMu     sync.Mutex
	gameCancel context.CancelFunc

	// gameSource lets tests replace the screen grabber with a test pattern.
	gameSource func(w, h, fps int) []string
)

func ffmpegPath() string {
	name := "ffmpeg"
	if runtime.GOOS == "windows" {
		name = "ffmpeg.exe"
	}
	if exe, err := os.Executable(); err == nil {
		p := filepath.Join(filepath.Dir(exe), name)
		if st, e := os.Stat(p); e == nil && !st.IsDir() {
			return p
		}
	}
	if st, e := os.Stat(engineExe()); e == nil && !st.IsDir() && st.Size() > 1<<20 {
		return engineExe()
	}
	if p, err := exec.LookPath(name); err == nil {
		return p
	}
	return ""
}

// gameAvailable: this PC can host games at all (the engine may still need its one-time fetch).
func gameAvailable() bool { return runtime.GOOS == "windows" }

type encoder struct {
	name string
	args []string
}

func bitrate(q string) string {
	switch q {
	case "fast":
		return "5M"
	case "best":
		return "16M"
	}
	return "9M"
}

// encoders in order of preference; the first one that really produces video wins.
func encoders(q string, fps int) []encoder {
	b := bitrate(q)
	g := strconv.Itoa(fps)
	common := []string{"-b:v", b, "-maxrate", b, "-bufsize", "2M", "-g", g, "-bf", "0", "-pix_fmt", "yuv420p"}
	list := []encoder{
		{"nvenc", append([]string{"-c:v", "h264_nvenc", "-preset", "p1", "-tune", "ll", "-rc", "cbr", "-profile:v", "main", "-forced-idr", "1"}, common...)},
		{"amf", append([]string{"-c:v", "h264_amf", "-usage", "ultralowlatency", "-quality", "speed", "-rc", "cbr"}, common...)},
		{"qsv", append([]string{"-c:v", "h264_qsv", "-preset", "veryfast", "-look_ahead", "0"}, common...)},
	}
	return append(list, encoder{"x264", append([]string{"-c:v", "libx264", "-preset", "ultrafast", "-tune", "zerolatency",
		"-profile:v", "baseline", "-x264-params", "repeat-headers=1:scenecut=0"}, common...)})
}

func grabArgs(w, h, fps int, mode int) []string {
	if gameSource != nil {
		return gameSource(w, h, fps)
	}
	scale := fmt.Sprintf("scale=%d:%d:force_original_aspect_ratio=decrease,pad=%d:%d:(ow-iw)/2:(oh-ih)/2,format=yuv420p", w, h, w, h)
	if mode == 0 { // Desktop Duplication: also sees full-screen games
		return []string{"-f", "lavfi", "-i", fmt.Sprintf("ddagrab=output_idx=0:framerate=%d:draw_mouse=1,hwdownload,format=bgra,%s", fps, scale)}
	}
	return []string{"-f", "gdigrab", "-framerate", strconv.Itoa(fps), "-draw_mouse", "1", "-i", "desktop", "-vf", scale}
}

// startEncoder runs ffmpeg and waits until it produced its first bytes. ok=false means try the next one.
func startEncoder(ctx context.Context, ff string, in []string, e encoder) (io.ReadCloser, func(), []byte, bool) {
	args := append([]string{"-hide_banner", "-loglevel", "error", "-fflags", "nobuffer", "-flags", "low_delay"}, in...)
	args = append(args, e.args...)
	args = append(args, "-an", "-f", "h264", "-flush_packets", "1", "pipe:1")
	cctx, cancel := context.WithCancel(ctx)
	cmd := newCmd(cctx, ff, args)
	out, err := cmd.StdoutPipe()
	if err != nil {
		cancel()
		return nil, nil, nil, false
	}
	if err := cmd.Start(); err != nil {
		cancel()
		return nil, nil, nil, false
	}
	stop := func() { cancel(); _ = cmd.Wait() }
	first := make(chan []byte, 1)
	go func() {
		buf := make([]byte, 64*1024)
		n, _ := out.Read(buf)
		first <- append([]byte(nil), buf[:n]...)
	}()
	select {
	case b := <-first:
		if len(b) == 0 {
			stop()
			return nil, nil, nil, false
		}
		return out, stop, b, true
	case <-time.After(5 * time.Second):
		stop()
		return nil, nil, nil, false
	}
}

// apiGameVideo streams raw H.264 (Annex B) until the viewer goes away.
func (a *App) apiGameVideo(w http.ResponseWriter, r *http.Request) {
	ff := ffmpegPath()
	if ff == "" {
		http.Error(w, "streaming engine missing", 503)
		return
	}
	q := r.URL.Query()
	wd, _ := strconv.Atoi(q.Get("w"))
	ht, _ := strconv.Atoi(q.Get("h"))
	fps, _ := strconv.Atoi(q.Get("fps"))
	if wd < 320 || wd > 3840 {
		wd = 1280
	}
	if ht < 240 || ht > 2160 {
		ht = 720
	}
	wd, ht = wd&^1, ht&^1
	if fps < 15 || fps > 60 {
		fps = 30
	}

	// one viewer at a time: a new one takes over
	gameMu.Lock()
	if gameCancel != nil {
		gameCancel()
	}
	ctx, cancel := context.WithCancel(r.Context())
	gameCancel = cancel
	gameMu.Unlock()
	defer cancel()

	var out io.ReadCloser
	var stop func()
	var first []byte
	name := ""
	found := false
	for mode := 0; mode < 2 && !found; mode++ {
		for _, e := range encoders(q.Get("q"), fps) {
			if ctx.Err() != nil {
				return
			}
			if o, s, f, ok := startEncoder(ctx, ff, grabArgs(wd, ht, fps, mode), e); ok {
				out, stop, first, name, found = o, s, f, e.name, true
				break
			}
		}
	}
	if !found {
		http.Error(w, "could not start the encoder", 503)
		return
	}
	defer stop()
	defer HoldAwake()()

	w.Header().Set("Content-Type", "video/h264")
	w.Header().Set("Cache-Control", "no-store")
	w.Header().Set("X-Encoder", name)
	w.Header().Set("X-Size", fmt.Sprintf("%dx%d", wd, ht))
	w.WriteHeader(200)
	fl, _ := w.(http.Flusher)
	_, _ = w.Write(first)
	if fl != nil {
		fl.Flush()
	}
	buf := make([]byte, 64*1024)
	for {
		n, err := out.Read(buf)
		if n > 0 {
			if _, werr := w.Write(buf[:n]); werr != nil {
				return
			}
			if fl != nil {
				fl.Flush()
			}
		}
		if err != nil {
			return
		}
	}
}

// apiGameAudio streams what the PC is playing as 16-bit stereo PCM. The rate is in X-Rate.
func (a *App) apiGameAudio(w http.ResponseWriter, r *http.Request) {
	rate, read, closeFn, err := openLoopback()
	if err != nil {
		http.Error(w, "no audio capture", 503)
		return
	}
	defer closeFn()
	w.Header().Set("Content-Type", "audio/L16")
	w.Header().Set("X-Rate", strconv.Itoa(rate))
	w.WriteHeader(200)
	fl, _ := w.(http.Flusher)
	for r.Context().Err() == nil {
		pcm, err := read()
		if err != nil {
			return
		}
		if len(pcm) > 0 {
			if _, werr := w.Write(pcm); werr != nil {
				return
			}
			if fl != nil {
				fl.Flush()
			}
		}
	}
}
