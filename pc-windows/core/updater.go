package core

import (
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"sync"
	"time"
)

// sumRe reads the checksum lines the release text carries: "sha256 <64 hex> <file name>".
var sumRe = regexp.MustCompile(`(?m)^sha256\s+([0-9a-fA-F]{64})\s+(\S+)`)

// updState is what the Update screen shows while a new version is coming in.
var updState struct {
	sync.Mutex
	Busy  bool
	Pct   int
	Text  string
	Error string
}

func setUpd(f func()) { updState.Lock(); f(); updState.Unlock() }

var buildRe = regexp.MustCompile(`build=(\d+)`)

type latestInfo struct {
	OK    bool
	Build int
	Name  string
	Asset string
	Sum   string
	Err   string
}

func curBuild() int {
	n, _ := strconv.Atoi(Build)
	return n
}

// releaseBase serves the newest release files as plain downloads. The GitHub API is not used: it
// allows only 60 calls an hour per internet address, which many homes share.
var releaseBase = "https://github.com/" + repoOwner + "/" + repoName + "/releases/latest/download/"

// latest reads version.txt of the newest release: "build=NUMBER" and the SHA-256 of every file.
func latest() latestInfo {
	resp, err := (&http.Client{Timeout: 15 * time.Second}).Get(releaseBase + "version.txt")
	if err != nil {
		return latestInfo{Err: "No internet, cannot check right now"}
	}
	defer resp.Body.Close()
	body, err := io.ReadAll(io.LimitReader(resp.Body, 64<<10))
	if resp.StatusCode != 200 || err != nil {
		return latestInfo{Err: "Cannot reach the download page right now"}
	}
	info := latestInfo{OK: true, Name: "SyncDecK (latest)"}
	if m := buildRe.FindSubmatch(body); m != nil {
		info.Build, _ = strconv.Atoi(string(m[1]))
	}
	for _, m := range sumRe.FindAllStringSubmatch(string(body), -1) {
		if m[2] == "SyncDecK-Setup.exe" {
			info.Sum, info.Asset = strings.ToLower(m[1]), releaseBase+m[2]
		}
	}
	return info
}

func (i latestInfo) newer() bool {
	return i.OK && curBuild() > 0 && i.Build > curBuild() && i.Asset != ""
}

var seenUpdate struct {
	sync.Mutex
	build int
}

// availableBuild is the newer build found by the background check, or 0.
func availableBuild() int {
	seenUpdate.Lock()
	defer seenUpdate.Unlock()
	return seenUpdate.build
}

func lookForUpdate() latestInfo {
	info := latest()
	if info.OK {
		seenUpdate.Lock()
		seenUpdate.build = 0
		if info.newer() {
			seenUpdate.build = info.Build
		}
		seenUpdate.Unlock()
	}
	return info
}

// uiUpdate: GET tells if a newer version exists; POST ?apply=1 downloads it and installs it silently.
func (a *App) uiUpdate(w http.ResponseWriter, r *http.Request) {
	if r.URL.Query().Get("status") == "1" {
		updState.Lock()
		defer updState.Unlock()
		writeJSON(w, 200, map[string]any{"ok": true, "busy": updState.Busy, "pct": updState.Pct, "text": updState.Text, "error": updState.Error})
		return
	}
	info := lookForUpdate()
	if !info.OK {
		writeJSON(w, 200, map[string]any{"ok": false, "error": info.Err})
		return
	}
	if r.Method == http.MethodPost && r.URL.Query().Get("apply") == "1" {
		if !info.newer() {
			writeJSON(w, 200, map[string]any{"ok": false, "error": "You already have the latest version"})
			return
		}
		updState.Lock()
		if updState.Busy {
			updState.Unlock()
			writeJSON(w, 200, map[string]any{"ok": true, "installing": true})
			return
		}
		updState.Busy, updState.Pct, updState.Text, updState.Error = true, 0, "Downloading", ""
		updState.Unlock()
		go func() {
			err := a.applyUpdate(info)
			if err != nil {
				setUpd(func() { updState.Busy, updState.Error = false, err.Error() })
				return
			}
			setUpd(func() { updState.Pct, updState.Text = 100, "Installing, the app restarts by itself" })
			time.Sleep(1500 * time.Millisecond)
			os.Exit(0)
		}()
		writeJSON(w, 200, map[string]any{"ok": true, "installing": true})
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true, "current": Version, "build": info.Build, "latest": info.Name, "newer": info.newer()})
}

func (a *App) applyUpdate(info latestInfo) error {
	c := &http.Client{Timeout: 10 * time.Minute}
	resp, err := c.Get(info.Asset)
	if err != nil {
		return errors.New("download failed")
	}
	defer resp.Body.Close()
	if resp.StatusCode != 200 {
		return errors.New("download failed")
	}
	if info.Sum == "" {
		return errors.New("this release has no checksum, not installing")
	}
	dir, err := os.MkdirTemp("", "syncdeck-update-")
	if err != nil {
		return errors.New("cannot save the update")
	}
	path := filepath.Join(dir, "SyncDecK-Setup.exe")
	f, err := os.Create(path)
	if err != nil {
		return errors.New("cannot save the update")
	}
	h := sha256.New()
	n, err := io.Copy(io.MultiWriter(f, h), &countReader{r: resp.Body, total: resp.ContentLength, cb: func(p int) {
		setUpd(func() { updState.Pct = p })
	}})
	f.Close()
	if err != nil || n < 1_000_000 {
		return errors.New("download incomplete")
	}
	if hex.EncodeToString(h.Sum(nil)) != info.Sum {
		os.Remove(path)
		return errors.New("the download did not match, try again")
	}
	return osRunInstaller(path)
}

// StartUpdater looks for a newer version soon after start and then every few hours. At start-up it
// also installs it (never twice for the same build, so it cannot loop); later it only shows a button.
func (a *App) StartUpdater() {
	go func() {
		time.Sleep(25 * time.Second)
		info := lookForUpdate()
		if info.newer() && a.Cfg.LastAutoBuild() != info.Build {
			_ = a.Cfg.Update(func(c *Config) { c.AutoBuild = info.Build })
			if a.applyUpdate(info) == nil {
				time.Sleep(time.Second)
				os.Exit(0)
			}
		}
		for {
			wait := 3 * time.Hour
			if !info.OK {
				wait = 10 * time.Minute // no internet yet
			}
			time.Sleep(wait)
			info = lookForUpdate()
		}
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
