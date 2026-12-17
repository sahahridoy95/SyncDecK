//go:build !windows

package core

// ReadSysInfo reports nothing on platforms where the PC app is not shipped.
func ReadSysInfo() SysInfo {
	return SysInfo{CPU: -1, RAMUsed: -1, DiskFree: -1, UptimeSec: -1}
}
