//go:build !windows

package core

func AutostartSupported() bool   { return false }
func AutostartEnabled() bool     { return false }
func SetAutostart(on bool) error { return nil }
