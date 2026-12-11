package core

import (
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"strconv"
	"time"
)

var buildRe = regexp.MustCompile(`build=(\d+)`)

type latestInfo struct {
	OK    bool
	Build int
	Name  string
	Asset string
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
		if err := a.applyUpdate(info); err != nil {
			writeJSON(w, 200, map[string]any{"ok": false, "error": err.Error()})
			return
		}
		writeJSON(w, 200, map[string]any{"ok": true, "installing": true})
		go func() { time.Sleep(1500 * time.Millisecond); os.Exit(0) }()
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
	path := filepath.Join(os.TempDir(), "SyncDecK-Setup.exe")
	f, err := os.Create(path)
	if err != nil {
		return errors.New("cannot save the update")
	}
	n, err := io.Copy(f, resp.Body)
	f.Close()
	if err != nil || n < 1_000_000 {
		return errors.New("download incomplete")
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
