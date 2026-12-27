package core

import (
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"net/url"
	"os"
	"path"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"
)

// Daily versioned backup of one folder, and "paste a link, the PC downloads it".

const backupKeep = 5

type backupState struct {
	Dir  string `json:"dir"`
	Last int64  `json:"last"`
	Err  string `json:"err,omitempty"`
}

type backupBox struct {
	mu   sync.Mutex // guards state
	run  sync.Mutex // one backup at a time
	path string
	st   backupState
}

func (b *backupBox) load() {
	if d, err := os.ReadFile(b.path); b.path != "" && err == nil {
		_ = json.Unmarshal(d, &b.st)
	}
}

func (b *backupBox) get() backupState {
	b.mu.Lock()
	defer b.mu.Unlock()
	return b.st
}

func (b *backupBox) set(f func(*backupState)) {
	b.mu.Lock()
	defer b.mu.Unlock()
	f(&b.st)
	if d, err := json.Marshal(b.st); err == nil && b.path != "" {
		_ = os.WriteFile(b.path, d, 0o600)
	}
}

// makeBackup zips dir into outDir with a time stamp and keeps only the newest few versions.
func makeBackup(dir, outDir string, now time.Time) (string, error) {
	fi, err := os.Stat(dir)
	if err != nil || !fi.IsDir() {
		return "", errors.New("the folder is not there")
	}
	if err := os.MkdirAll(outDir, 0o755); err != nil {
		return "", err
	}
	base := filepath.Base(filepath.Clean(dir))
	if base == "." || strings.HasSuffix(base, ":") || base == string(filepath.Separator) {
		base = "drive"
	}
	out := filepath.Join(outDir, base+"_"+now.Format("20060102-150405")+".zip")
	if err := zipTo(dir, out+".part", outDir); err != nil {
		return "", err
	}
	if err := os.Rename(out+".part", out); err != nil {
		return "", err
	}
	var old []string
	ents, _ := os.ReadDir(outDir)
	for _, e := range ents {
		n := e.Name()
		if strings.HasPrefix(n, base+"_") && strings.HasSuffix(n, ".zip") && len(n) == len(base)+len("_20060102-150405.zip") {
			old = append(old, n)
		}
	}
	sort.Strings(old)
	for len(old) > backupKeep {
		_ = os.Remove(filepath.Join(outDir, old[0]))
		old = old[1:]
	}
	return out, nil
}

func (a *App) runBackup() error {
	a.backup.run.Lock()
	defer a.backup.run.Unlock()
	dir := a.backup.get().Dir
	if dir == "" {
		return errors.New("choose a folder first")
	}
	_, err := makeBackup(dir, filepath.Join(downloadDir(), "Backups"), time.Now())
	a.backup.set(func(s *backupState) {
		if err != nil {
			s.Err = err.Error()
		} else {
			s.Err, s.Last = "", time.Now().Unix()
		}
	})
	return err
}

// watchBackup makes a new version once a day while the app runs.
func (a *App) watchBackup(stop <-chan struct{}) {
	t := time.NewTicker(30 * time.Minute)
	defer t.Stop()
	for {
		select {
		case <-stop:
			return
		case <-t.C:
			if s := a.backup.get(); s.Dir != "" && a.Active() && time.Now().Unix()-s.Last > 24*3600 {
				_ = a.runBackup()
			}
		}
	}
}

func (a *App) uiBackup(w http.ResponseWriter, r *http.Request) {
	if r.Method == http.MethodPost {
		var q struct{ Op string }
		if readJSON(r, &q) != nil {
			writeJSON(w, 400, map[string]any{"ok": false})
			return
		}
		switch q.Op {
		case "pick":
			dir, err := PickFolder()
			if err != nil {
				writeJSON(w, 500, map[string]any{"ok": false, "error": err.Error()})
				return
			}
			if dir != "" {
				a.backup.set(func(s *backupState) { *s = backupState{Dir: dir} })
			}
		case "now":
			if err := a.runBackup(); err != nil {
				writeJSON(w, 500, map[string]any{"ok": false, "error": err.Error()})
				return
			}
		case "stop":
			a.backup.set(func(s *backupState) { *s = backupState{} })
		}
	}
	writeJSON(w, 200, map[string]any{"ok": true, "state": a.backup.get()})
}

const linkMax = 4 << 30

// fetchLink saves a web address into dir and returns the file name.
func fetchLink(c *http.Client, raw, dir string) (string, error) {
	u, err := url.Parse(strings.TrimSpace(raw))
	if err != nil || (u.Scheme != "http" && u.Scheme != "https") || u.Host == "" {
		return "", errors.New("use an address that starts with http:// or https://")
	}
	resp, err := c.Get(u.String())
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	if resp.StatusCode != 200 {
		return "", errors.New("the site answered " + resp.Status)
	}
	name := path.Base(resp.Request.URL.Path)
	name = strings.Map(func(r rune) rune {
		if r < 32 || strings.ContainsRune(`<>:"/\\|?*`, r) {
			return '_'
		}
		return r
	}, name)
	name = strings.Trim(name, ". ")
	if name == "" || name == "_" {
		name = "download"
	}
	if len(name) > 120 {
		name = name[len(name)-120:]
		name = strings.ToValidUTF8(name, "")
	}
	f, err := os.CreateTemp(dir, "link-*.part")
	if err != nil {
		return "", err
	}
	n, err := io.Copy(f, io.LimitReader(resp.Body, linkMax+1))
	if cerr := f.Close(); err == nil {
		err = cerr
	}
	if err == nil && n > linkMax {
		err = errors.New("the file is bigger than 4 GB")
	}
	if err != nil {
		os.Remove(f.Name())
		return "", err
	}
	out := uniquePath(dir, name)
	if err := os.Rename(f.Name(), out); err != nil {
		os.Remove(f.Name())
		return "", err
	}
	return filepath.Base(out), nil
}

func (a *App) uiLinkGet(w http.ResponseWriter, r *http.Request) {
	var q struct{ URL string }
	if r.Method != http.MethodPost || readJSON(r, &q) != nil {
		writeJSON(w, 400, map[string]any{"ok": false})
		return
	}
	name, err := fetchLink(a.stream, q.URL, downloadDir())
	if err != nil {
		writeJSON(w, 502, map[string]any{"ok": false, "error": err.Error()})
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true, "name": name})
}
