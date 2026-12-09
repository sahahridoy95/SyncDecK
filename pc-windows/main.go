package main

import (
	"log"

	"syncdeck/core"
)

func main() {
	cfg, err := core.LoadConfig()
	if err != nil {
		log.Fatal(err)
	}
	app := core.New(cfg, core.UDPPort, core.HTTPPort)
	if err := app.Start(); err != nil {
		log.Fatal("SyncDecK is probably already running: ", err)
	}
	app.StartUpdater() // installs a newer version by itself, once, at start-up
	run(app) // tray on Windows; console on other systems (for testing)
}
