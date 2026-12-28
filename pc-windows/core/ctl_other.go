//go:build !windows

package core

import "errors"

// Stand-ins so the core builds and tests on any system. Real actions are in ctl_windows.go.
var clipboard string

func osKey(name string, down bool)             {}
func osText(s string)                          {}
func osMouseMove(dx, dy int)                   {}
func osMouseButton(b string, down bool)        {}
func osMouseAbs(x, y float64)                  {}
func osScroll(dy int)                          {}
func osMedia(k string)                         {}
func osVolume(d int)                           {}
func osBrightnessGet() (int, bool)             { return 0, false }
func osBrightnessSet(n int) bool               { return false }
func osPower(k string)                         {}
func osOpenURL(u string) bool                  { return false }
func osClipGet() string                        { return clipboard }
func osClipSet(s string)                       { clipboard = s }
func osApps() []AppEntry                       { return []AppEntry{} }
func osLaunch(id string) error                 { return errors.New("not supported") }
func osScreenJPEG(maxW, q int) ([]byte, error) { return nil, errors.New("not supported") }

func osTasks() []map[string]string  { return []map[string]string{} }
func osKill(id string) bool         { return false }
func osRing()                       {}
func osMessage(string)              {}
func osWindow(id, what string) bool { return false }

func osRunInstaller(path string) error { return errors.New("updates are for Windows only") }
