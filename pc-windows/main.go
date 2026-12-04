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
	run(app) // tray on Windows; console on other systems (for testing)
}
