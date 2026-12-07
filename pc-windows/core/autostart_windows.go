//go:build windows

package core

import (
	"os"
	"os/exec"
	"syscall"
)

const runKey = `HKCU\Software\Microsoft\Windows\CurrentVersion\Run`

func reg(args ...string) error {
	c := exec.Command("reg", args...)
	c.SysProcAttr = &syscall.SysProcAttr{HideWindow: true}
	return c.Run()
}

func AutostartSupported() bool { return true }

func AutostartEnabled() bool { return reg("query", runKey, "/v", "SyncDecK") == nil }

func SetAutostart(on bool) error {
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
