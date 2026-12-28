//go:build windows

package core

import (
	"os"
	"path/filepath"
	"syscall"
	"unsafe"
)

var (
	k32           = syscall.NewLazyDLL("kernel32.dll")
	shell32       = syscall.NewLazyDLL("shell32.dll")
	procExecState = k32.NewProc("SetThreadExecutionState")
	procShellEx   = shell32.NewProc("ShellExecuteW")
)

func osKeepAwake(on bool) {
	const continuous, system, display = 0x80000000, 0x1, 0x2
	if on {
		procExecState.Call(uintptr(continuous | system | display))
	} else {
		procExecState.Call(uintptr(continuous))
	}
}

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
