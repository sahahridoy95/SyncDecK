//go:build !windows

package main

import (
	"fmt"
	"os"
	"os/signal"

	"syncdeck/core"
)

func run(app *core.App) {
	fmt.Println("SyncDecK running. Dashboard:", app.DashboardURL())
	c := make(chan os.Signal, 1)
	signal.Notify(c, os.Interrupt)
	<-c
	app.Stop()
}
