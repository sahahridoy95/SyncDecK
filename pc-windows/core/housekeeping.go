package core

import "sync/atomic"

var awakeCount int32

// HoldAwake keeps the PC awake until the returned function is called.
func HoldAwake() func() {
	if atomic.AddInt32(&awakeCount, 1) == 1 {
		osKeepAwake(true)
	}
	return func() {
		if atomic.AddInt32(&awakeCount, -1) == 0 {
			osKeepAwake(false)
		}
	}
}

// EnsureFirewall is called once shortly after start-up.
func EnsureFirewall() { osEnsureFirewall() }
