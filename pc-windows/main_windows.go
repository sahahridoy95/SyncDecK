//go:build windows

package main

import (
	"os"
	"os/exec"
	"path/filepath"
	"syscall"
	"time"

	"github.com/getlantern/systray"

	"syncdeck/core"
)

// openBrowser shows the dashboard in its own app window (Edge or Chrome without tabs or address bar).
// If neither is found it falls back to the default browser.
func openBrowser(url string) {
	roots := []string{os.Getenv("ProgramFiles(x86)"), os.Getenv("ProgramFiles"), os.Getenv("LocalAppData")}
	rel := []string{
		`Microsoft\Edge\Application\msedge.exe`,
		`Google\Chrome\Application\chrome.exe`,
	}
	data := filepath.Join(os.Getenv("LocalAppData"), "SyncDecK", "window")
	for _, r := range rel {
		for _, root := range roots {
			if root == "" {
				continue
			}
			p := filepath.Join(root, r)
			if _, err := os.Stat(p); err == nil {
				c := exec.Command(p, "--app="+url, "--window-size=1180,780", "--user-data-dir="+data, "--no-first-run")
				if c.Start() == nil {
					return
				}
			}
		}
	}
	c := exec.Command("rundll32", "url.dll,FileProtocolHandler", url)
	c.SysProcAttr = &syscall.SysProcAttr{HideWindow: true}
	_ = c.Start()
}

func startedInBackground() bool {
	for _, a := range os.Args[1:] {
		if a == "--background" {
			return true
		}
	}
	return false
}

func run(app *core.App) {
	go func() { time.Sleep(6 * time.Second); core.EnsureFirewall() }()
	app.ShowUI = func() { openBrowser(app.DashboardURL()) }
	systray.Run(func() {
		systray.SetIcon(core.IconICO())
		systray.SetTooltip("SyncDecK")
		open := systray.AddMenuItem("Open dashboard", "")
		auto := systray.AddMenuItemCheckbox("Start with Windows", "", core.AutostartEnabled())
		systray.AddSeparator()
		quit := systray.AddMenuItem("Quit SyncDecK", "")
		if !startedInBackground() {
			openBrowser(app.DashboardURL()) // a normal launch shows the dashboard; Windows start-up stays quiet in the tray
		}
		go func() {
			for {
				select {
				case <-open.ClickedCh:
					openBrowser(app.DashboardURL())
				case <-auto.ClickedCh:
					on := !auto.Checked()
					if core.SetAutostart(on) == nil {
						if on {
							auto.Check()
						} else {
							auto.Uncheck()
						}
					}
				case <-quit.ClickedCh:
					systray.Quit()
					return
				}
			}
		}()
	}, func() { app.Stop() })
}
