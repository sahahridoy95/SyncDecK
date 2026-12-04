//go:build windows

package main

import (
	"os/exec"
	"syscall"

	"github.com/getlantern/systray"

	"syncdeck/core"
)

func openBrowser(url string) {
	c := exec.Command("rundll32", "url.dll,FileProtocolHandler", url)
	c.SysProcAttr = &syscall.SysProcAttr{HideWindow: true}
	_ = c.Start()
}

func run(app *core.App) {
	systray.Run(func() {
		systray.SetIcon(core.IconICO())
		systray.SetTooltip("SyncDecK")
		open := systray.AddMenuItem("Open dashboard", "")
		auto := systray.AddMenuItemCheckbox("Start with Windows", "", core.AutostartEnabled())
		systray.AddSeparator()
		quit := systray.AddMenuItem("Quit SyncDecK", "")
		openBrowser(app.DashboardURL()) // first launch shows the dashboard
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
