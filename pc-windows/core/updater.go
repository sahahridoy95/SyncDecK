package core

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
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

// latest reads the newest published release. The release text holds "build=NUMBER".
func latest() latestInfo {
	req, _ := http.NewRequest("GET", "https://api.github.com/repos/"+repoOwner+"/"+repoName+"/releases/latest", nil)
	req.Header.Set("Accept", "application/vnd.github+json")
	resp, err := (&http.Client{Timeout: 8 * time.Second}).Do(req)
	if err != nil {
		return latestInfo{Err: "No internet, cannot check right now"}
	}
	defer resp.Body.Close()
	if resp.StatusCode != 200 {
		return latestInfo{Err: "Cannot see releases right now"}
	}
	var rel struct {
		Name   string `json:"name"`
		Body   string `json:"body"`
		Assets []struct {
			Name string `json:"name"`
			URL  string `json:"browser_download_url"`
		} `json:"assets"`
	}
	if json.NewDecoder(resp.Body).Decode(&rel) != nil {
		return latestInfo{Err: "Unexpected answer from GitHub"}
	}
	info := latestInfo{OK: true, Name: rel.Name}
	if m := buildRe.FindStringSubmatch(rel.Body); m != nil {
		info.Build, _ = strconv.Atoi(m[1])
	}
	for _, m := range sumRe.FindAllStringSubmatch(rel.Body, -1) {
		if m[2] == "SyncDecK-Setup.exe" {
			info.Sum = strings.ToLower(m[1])
		}
	}
	for _, a := range rel.Assets {
		if a.Name == "SyncDecK-Setup.exe" {
			info.Asset = a.URL
		}
	}
	return info
}

func (i latestInfo) newer() bool {
	return i.OK && curBuild() > 0 && i.Build > curBuild() && i.Asset != ""
}

// uiUpdate: GET tells if a newer version exists; POST ?apply=1 downloads it and installs it silently.
func (a *App) uiUpdate(w http.ResponseWriter, r *http.Request) {
	if r.URL.Query().Get("status") == "1" {
		updState.Lock()
		defer updState.Unlock()
		writeJSON(w, 200, map[string]any{"ok": true, "busy": updState.Busy, "pct": updState.Pct, "text": updState.Text, "error": updState.Error})
		return
	}
	info := latest()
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

// StartUpdater installs a newer version once at start-up (never twice for the same build, so it cannot loop).
func (a *App) StartUpdater() {
	go func() {
		time.Sleep(25 * time.Second)
		info := latest()
		if !info.newer() || a.Cfg.LastAutoBuild() == info.Build {
			return
		}
		_ = a.Cfg.Update(func(c *Config) { c.AutoBuild = info.Build })
		if a.applyUpdate(info) == nil {
			time.Sleep(time.Second)
			os.Exit(0)
		}
	}()
}
