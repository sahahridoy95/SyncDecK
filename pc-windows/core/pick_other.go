//go:build !windows

package core

import "errors"

func PickFolder() (string, error) {
	return "", errors.New("folder chooser is only available on Windows")
}
func PickFile() (string, error) { return "", errors.New("file chooser is only available on Windows") }
