package core

import (
	"archive/zip"
	"errors"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"sync"
	"time"
)

// The game streaming engine (ffmpeg) is fetched once, by the app itself, the first time a phone or TV
// asks to play a PC game. It then lives in the user's own app-data folder and is reused.

const engineURL = "https://github.com/sahahridoy95/SyncDecK/releases/latest/download/ffmpeg-engine.zip"

type engineInfo struct {
	mu    sync.Mutex
	busy  bool
	pct   int
	err   string
	until time.Time
}

var eng engineInfo

func engineDir() string {
	base := os.Getenv("LocalAppData")
	if base == "" {
		if h, err := os.UserHomeDir(); err == nil {
			base = h
		}
	}
	return filepath.Join(base, "SyncDecK", "engine")
}

func engineExe() string {
	n := "ffmpeg"
	if runtime.GOOS == "windows" {
		n = "ffmpeg.exe"
	}
	return filepath.Join(engineDir(), n)
}

// EngineStatus: ready, percent while downloading, last error.
func EngineStatus() (ready bool, pct int, busy bool, errText string) {
	eng.mu.Lock()
	defer eng.mu.Unlock()
	return ffmpegPath() != "", eng.pct, eng.busy, eng.err
}

// EnsureEngine starts the one-time download if it is not there yet. Safe to call many times.
func EnsureEngine() {
	if ffmpegPath() != "" {
		return
	}
	eng.mu.Lock()
	if eng.busy || time.Now().Before(eng.until) {
		eng.mu.Unlock()
		return
	}
	eng.busy, eng.pct, eng.err = true, 0, ""
	eng.mu.Unlock()
	go func() {
		err := downloadEngine(engineURL, engineExe(), func(p int) {
			eng.mu.Lock()
			eng.pct = p
			eng.mu.Unlock()
		})
		eng.mu.Lock()
		eng.busy = false
		if err != nil {
			eng.err = "Could not get the game engine. Check the internet once and try again."
			eng.until = time.Now().Add(20 * time.Second)
		}
		eng.mu.Unlock()
	}()
}

type countReader struct {
	r     io.Reader
	n     int64
	total int64
	cb    func(int)
}

func (c *countReader) Read(p []byte) (int, error) {
	n, err := c.r.Read(p)
	c.n += int64(n)
	if c.total > 0 && c.cb != nil {
		c.cb(int(c.n * 100 / c.total))
	}
	return n, err
}

func downloadEngine(url, dest string, progress func(int)) error {
	if err := os.MkdirAll(filepath.Dir(dest), 0o755); err != nil {
		return err
	}
	tmp := dest + ".zip.part"
	defer os.Remove(tmp)
	c := &http.Client{Timeout: 15 * time.Minute}
	resp, err := c.Get(url)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode != 200 {
		return errors.New("download refused")
	}
	f, err := os.Create(tmp)
	if err != nil {
		return err
	}
	_, err = io.Copy(f, &countReader{r: resp.Body, total: resp.ContentLength, cb: progress})
	f.Close()
	if err != nil {
		return err
	}
	return extractExe(tmp, dest)
}

// extractExe pulls the single ffmpeg executable out of the zip and puts it in place atomically.
func extractExe(zipPath, dest string) error {
	zr, err := zip.OpenReader(zipPath)
	if err != nil {
		return err
	}
	defer zr.Close()
	want := strings.ToLower(filepath.Base(dest))
	for _, f := range zr.File {
		if f.FileInfo().IsDir() || strings.ToLower(filepath.Base(f.Name)) != want {
			continue
		}
		rc, err := f.Open()
		if err != nil {
			return err
		}
		part := dest + ".part"
		out, err := os.OpenFile(part, os.O_CREATE|os.O_WRONLY|os.O_TRUNC, 0o755)
		if err != nil {
			rc.Close()
			return err
		}
		_, err = io.Copy(out, rc)
		rc.Close()
		out.Close()
		if err != nil {
			os.Remove(part)
			return err
		}
		return os.Rename(part, dest)
	}
	return errors.New("engine file not found in package")
}
