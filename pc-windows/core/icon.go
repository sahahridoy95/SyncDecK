package core

import _ "embed"

//go:embed icon.ico
var iconICO []byte

// IconICO returns the SyncDecK tray icon. Artwork: brand/logo.svg.
func IconICO() []byte { return iconICO }
