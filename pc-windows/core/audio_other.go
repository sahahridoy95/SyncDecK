//go:build !windows

package core

import "errors"

func openLoopback() (int, func() ([]byte, error), func(), error) {
	return 0, nil, func() {}, errors.New("audio: only on Windows")
}
