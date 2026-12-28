//go:build windows

package core

import (
	"os"
	"os/exec"
	"sync"
	"syscall"
)

const runKey = `HKCU\Software\Microsoft\Windows\CurrentVersion\Run`

func reg(args ...string) error {
	c := exec.Command("reg", args...)
	c.SysProcAttr = &syscall.SysProcAttr{HideWindow: true}
	return c.Run()
}

func AutostartSupported() bool { return true }

// The dashboard asks for this on every refresh, so reg.exe is only run once and the answer is kept.
var autostartCache struct {
	sync.Mutex
	known, on bool
}

func AutostartEnabled() bool {
	autostartCache.Lock()
	defer autostartCache.Unlock()
	if !autostartCache.known {
		autostartCache.on = reg("query", runKey, "/v", "SyncDecK") == nil
		autostartCache.known = true
	}
	return autostartCache.on
}

func SetAutostart(on bool) error {
	autostartCache.Lock()
	autostartCache.known = false
	autostartCache.Unlock()
	if !on {
		_ = reg("delete", runKey, "/v", "SyncDecK", "/f")
		return nil
	}
	exe, err := os.Executable()
	if err != nil {
		return err
	}
	return reg("add", runKey, "/v", "SyncDecK", "/t", "REG_SZ", "/d", `"`+exe+`" --background`, "/f")
}
