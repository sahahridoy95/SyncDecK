//go:build !windows

package core

import (
	"context"
	"errors"
	"os/exec"
)

func newCmd(ctx context.Context, path string, args []string) *exec.Cmd {
	return exec.CommandContext(ctx, path, args...)
}

func openLoopback() (int, func() ([]byte, error), func(), error) {
	return 0, nil, func() {}, errors.New("not supported")
}

func osGames() []AppEntry { return nil }

func osLaunchGame(id string) error { return errors.New("not supported") }

func osKeepAwake(on bool) {}

func osEnsureFirewall() {}
