//go:build windows

package core

import (
	"syscall"
	"unsafe"
)

var (
	pGlobalMemoryStatus = kernel32.NewProc("GlobalMemoryStatusEx")
	pGetSystemTimes     = kernel32.NewProc("GetSystemTimes")
	pGetTickCount64     = kernel32.NewProc("GetTickCount64")
	pGetDiskFree        = kernel32.NewProc("GetDiskFreeSpaceExW")
)

type memStatusEx struct {
	Length               uint32
	MemoryLoad           uint32
	TotalPhys            uint64
	AvailPhys            uint64
	TotalPageFile        uint64
	AvailPageFile        uint64
	TotalVirtual         uint64
	AvailVirtual         uint64
	AvailExtendedVirtual uint64
}

func ftToU64(lo, hi uint32) uint64 { return uint64(hi)<<32 | uint64(lo) }

type fileTime struct{ Lo, Hi uint32 }

var lastIdle, lastTotal uint64

func cpuPercent() int {
	var idle, kern, user fileTime
	r, _, _ := pGetSystemTimes.Call(uintptr(unsafe.Pointer(&idle)), uintptr(unsafe.Pointer(&kern)), uintptr(unsafe.Pointer(&user)))
	if r == 0 {
		return -1
	}
	i := ftToU64(idle.Lo, idle.Hi)
	t := ftToU64(kern.Lo, kern.Hi) + ftToU64(user.Lo, user.Hi) // kernel time includes idle
	di, dt := i-lastIdle, t-lastTotal
	lastIdle, lastTotal = i, t
	if dt == 0 || lastTotal == t && di > dt {
		return -1
	}
	return int(100 - di*100/dt)
}

// ReadSysInfo reads CPU, memory, disk and uptime with plain Windows calls.
func ReadSysInfo() SysInfo {
	s := SysInfo{CPU: -1, RAMUsed: -1, DiskFree: -1, UptimeSec: -1}
	s.CPU = cpuPercent()
	var m memStatusEx
	m.Length = uint32(unsafe.Sizeof(m))
	if r, _, _ := pGlobalMemoryStatus.Call(uintptr(unsafe.Pointer(&m))); r != 0 {
		s.RAMUsed = int(m.MemoryLoad)
		s.RAMTotal = int64(m.TotalPhys)
	}
	if r, _, _ := pGetTickCount64.Call(); r != 0 {
		s.UptimeSec = int64(r) / 1000
	}
	root, _ := syscall.UTF16PtrFromString(`C:\`)
	var free, total, tfree uint64
	if r, _, _ := pGetDiskFree.Call(uintptr(unsafe.Pointer(root)), uintptr(unsafe.Pointer(&free)),
		uintptr(unsafe.Pointer(&total)), uintptr(unsafe.Pointer(&tfree))); r != 0 {
		s.DiskFree, s.DiskTotal = int64(free), int64(total)
	}
	return s
}
