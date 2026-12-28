//go:build !windows

package core

func osKeepAwake(on bool) {}

func osEnsureFirewall() {}
