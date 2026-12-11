//go:build windows

package core

import (
	"context"
	"encoding/json"
	"errors"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"sort"
	"strings"
	"syscall"
	"unsafe"
)

func newCmd(ctx context.Context, path string, args []string) *exec.Cmd {
	c := exec.CommandContext(ctx, path, args...)
	c.SysProcAttr = &syscall.SysProcAttr{HideWindow: true, CreationFlags: 0x08000000}
	return c
}

var (
	reAppID = regexp.MustCompile(`"appid"\s+"(\d+)"`)
	reName  = regexp.MustCompile(`"name"\s+"([^"]+)"`)
	rePath  = regexp.MustCompile(`"path"\s+"([^"]+)"`)
	reSafe  = regexp.MustCompile(`^[A-Za-z0-9_.\-]+$`)
)

func steamLibraries() []string {
	var roots []string
	for _, base := range []string{os.Getenv("ProgramFiles(x86)"), os.Getenv("ProgramFiles")} {
		if base != "" {
			roots = append(roots, filepath.Join(base, "Steam"))
		}
	}
	var libs []string
	seen := map[string]bool{}
	add := func(p string) {
		p = filepath.Join(p, "steamapps")
		if !seen[strings.ToLower(p)] {
			if st, err := os.Stat(p); err == nil && st.IsDir() {
				seen[strings.ToLower(p)] = true
				libs = append(libs, p)
			}
		}
	}
	for _, r := range roots {
		add(r)
		if b, err := os.ReadFile(filepath.Join(r, "steamapps", "libraryfolders.vdf")); err == nil {
			for _, m := range rePath.FindAllStringSubmatch(string(b), -1) {
				add(strings.ReplaceAll(m[1], `\\`, `\`))
			}
		}
	}
	return libs
}

// osGames lists installed Steam and Epic games. IDs look like "steam:730" or "epic:AppName".
func osGames() []AppEntry {
	var out []AppEntry
	for _, lib := range steamLibraries() {
		files, _ := filepath.Glob(filepath.Join(lib, "appmanifest_*.acf"))
		for _, f := range files {
			b, err := os.ReadFile(f)
			if err != nil {
				continue
			}
			id := reAppID.FindStringSubmatch(string(b))
			nm := reName.FindStringSubmatch(string(b))
			if id == nil || nm == nil {
				continue
			}
			l := strings.ToLower(nm[1])
			if strings.Contains(l, "redistributable") || strings.Contains(l, "steamworks") || strings.Contains(l, "steam linux runtime") {
				continue
			}
			out = append(out, AppEntry{ID: "steam:" + id[1], Name: nm[1]})
		}
	}
	pd := os.Getenv("ProgramData")
	if pd != "" {
		files, _ := filepath.Glob(filepath.Join(pd, "Epic", "EpicGamesLauncher", "Data", "Manifests", "*.item"))
		for _, f := range files {
			b, err := os.ReadFile(f)
			if err != nil {
				continue
			}
			var m struct {
				DisplayName string `json:"DisplayName"`
				AppName     string `json:"AppName"`
			}
			if json.Unmarshal(b, &m) == nil && m.DisplayName != "" && reSafe.MatchString(m.AppName) {
				out = append(out, AppEntry{ID: "epic:" + m.AppName, Name: m.DisplayName})
			}
		}
	}
	sort.Slice(out, func(i, j int) bool { return strings.ToLower(out[i].Name) < strings.ToLower(out[j].Name) })
	return out
}

func osLaunchGame(id string) error {
	var url string
	switch {
	case strings.HasPrefix(id, "steam:") && regexp.MustCompile(`^\d+$`).MatchString(id[6:]):
		url = "steam://rungameid/" + id[6:]
	case strings.HasPrefix(id, "epic:") && reSafe.MatchString(id[5:]):
		url = "com.epicgames.launcher://apps/" + id[5:] + "?action=launch&silent=true"
	default:
		return errors.New("bad id")
	}
	hidden("rundll32.exe", "url.dll,FileProtocolHandler", url)
	return nil
}

var (
	k32           = syscall.NewLazyDLL("kernel32.dll")
	procExecState = k32.NewProc("SetThreadExecutionState")
	shell32       = syscall.NewLazyDLL("shell32.dll")
	procShellEx   = shell32.NewProc("ShellExecuteW")
)

// osKeepAwake stops the PC from sleeping while it is streaming or sending a big file.
func osKeepAwake(on bool) {
	const continuous, system, display = 0x80000000, 0x1, 0x2
	if on {
		procExecState.Call(uintptr(continuous | system | display))
	} else {
		procExecState.Call(uintptr(continuous))
	}
}

// osEnsureFirewall asks Windows once (one "Yes" on the standard prompt) to let SyncDecK talk on private
// networks, so phones and TVs can find this PC without any other step. It never asks twice.
func osEnsureFirewall() {
	base := os.Getenv("LocalAppData")
	if base == "" {
		return
	}
	marker := filepath.Join(base, "SyncDecK", "firewall.done")
	if _, err := os.Stat(marker); err == nil {
		return
	}
	exe, err := os.Executable()
	if err != nil {
		return
	}
	_ = os.MkdirAll(filepath.Dir(marker), 0o755)
	_ = os.WriteFile(marker, []byte("1"), 0o644)
	args := `advfirewall firewall add rule name="SyncDecK" dir=in action=allow program="` + exe + `" profile=private,domain enable=yes`
	verb, _ := syscall.UTF16PtrFromString("runas")
	file, _ := syscall.UTF16PtrFromString("netsh.exe")
	par, _ := syscall.UTF16PtrFromString(args)
	procShellEx.Call(0, uintptr(unsafe.Pointer(verb)), uintptr(unsafe.Pointer(file)), uintptr(unsafe.Pointer(par)), 0, 0)
}
