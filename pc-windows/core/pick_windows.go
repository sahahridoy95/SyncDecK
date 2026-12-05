//go:build windows

package core

import (
	"os/exec"
	"strings"
	"syscall"
)

func ps(script string) (string, error) {
	c := exec.Command("powershell", "-NoProfile", "-NonInteractive", "-STA", "-Command", script)
	c.SysProcAttr = &syscall.SysProcAttr{HideWindow: true}
	out, err := c.Output()
	return strings.TrimSpace(string(out)), err
}

// PickFolder shows the normal Windows folder chooser. Empty string = cancelled.
func PickFolder() (string, error) {
	return ps(`Add-Type -AssemblyName System.Windows.Forms; $f=New-Object System.Windows.Forms.FolderBrowserDialog; $f.ShowNewFolderButton=$false; if($f.ShowDialog() -eq 'OK'){Write-Output $f.SelectedPath}`)
}

// PickFile shows the normal Windows file chooser. Empty string = cancelled.
func PickFile() (string, error) {
	return ps(`Add-Type -AssemblyName System.Windows.Forms; $f=New-Object System.Windows.Forms.OpenFileDialog; if($f.ShowDialog() -eq 'OK'){Write-Output $f.FileName}`)
}
