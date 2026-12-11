//go:build windows

package core

import (
	"errors"
	"runtime"
	"syscall"
	"time"
	"unsafe"
)

// WASAPI loopback: records "what you hear" from the default speakers, with no driver and no extra software.

type guid struct {
	d1 uint32
	d2 uint16
	d3 uint16
	d4 [8]byte
}

var (
	clsidEnumerator = guid{0xBCDE0395, 0xE52F, 0x467C, [8]byte{0x8E, 0x3D, 0xC4, 0x57, 0x92, 0x91, 0x69, 0x2E}}
	iidEnumerator   = guid{0xA95664D2, 0x9614, 0x4F35, [8]byte{0xA7, 0x46, 0xDE, 0x8D, 0xB6, 0x36, 0x17, 0xE6}}
	iidAudioClient  = guid{0x1CB9AD4C, 0xDBFA, 0x4C32, [8]byte{0xB1, 0x78, 0xC2, 0xF5, 0x68, 0xA7, 0x03, 0xB2}}
	iidCapture      = guid{0xC8ADBD64, 0xE71E, 0x48A0, [8]byte{0xA4, 0xDE, 0x18, 0x5C, 0x39, 0x5C, 0xD3, 0x17}}

	ole32             = syscall.NewLazyDLL("ole32.dll")
	procCoInit        = ole32.NewProc("CoInitializeEx")
	procCoCreate      = ole32.NewProc("CoCreateInstance")
	procCoTaskMemFree = ole32.NewProc("CoTaskMemFree")
)

type waveFormat struct {
	tag        uint16
	channels   uint16
	rate       uint32
	avgBytes   uint32
	blockAlign uint16
	bits       uint16
	cb         uint16
}

// com calls method number idx of a COM object.
func com(obj uintptr, idx uintptr, args ...uintptr) uintptr {
	vt := *(*uintptr)(unsafe.Pointer(obj))
	fn := *(*uintptr)(unsafe.Pointer(vt + idx*unsafe.Sizeof(uintptr(0))))
	var a [8]uintptr
	copy(a[:], args)
	r, _, _ := syscall.Syscall9(fn, uintptr(len(args)+1), obj, a[0], a[1], a[2], a[3], a[4], a[5], a[6], a[7])
	return r
}

func release(obj uintptr) {
	if obj != 0 {
		com(obj, 2)
	}
}

// openLoopback starts recording. read() returns the next chunk as 16-bit stereo PCM (it may be empty).
func openLoopback() (rate int, read func() ([]byte, error), closeFn func(), err error) {
	type result struct {
		rate  int
		read  func() ([]byte, error)
		close func()
		err   error
	}
	// COM wants its own thread; everything about this recording stays on it.
	reqs := make(chan func(), 4)
	done := make(chan result, 1)
	go func() {
		runtime.LockOSThread()
		defer runtime.UnlockOSThread()
		procCoInit.Call(0, 0) // multithreaded apartment
		var enum, dev, client, capture uintptr
		var wf *waveFormat
		fail := func(e error) { done <- result{err: e} }
		defer func() {
			release(capture)
			if client != 0 {
				com(client, 11)
			}
			release(client)
			release(dev)
			release(enum)
			if wf != nil {
				procCoTaskMemFree.Call(uintptr(unsafe.Pointer(wf)))
			}
		}()
		if hr, _, _ := procCoCreate.Call(uintptr(unsafe.Pointer(&clsidEnumerator)), 0, 23, uintptr(unsafe.Pointer(&iidEnumerator)), uintptr(unsafe.Pointer(&enum))); hr != 0 {
			fail(errors.New("audio: no enumerator"))
			return
		}
		if hr := com(enum, 4, 0, 0, uintptr(unsafe.Pointer(&dev))); hr != 0 { // render, console
			fail(errors.New("audio: no speakers"))
			return
		}
		if hr := com(dev, 3, uintptr(unsafe.Pointer(&iidAudioClient)), 23, 0, uintptr(unsafe.Pointer(&client))); hr != 0 {
			fail(errors.New("audio: no client"))
			return
		}
		if hr := com(client, 8, uintptr(unsafe.Pointer(&wf))); hr != 0 || wf == nil {
			fail(errors.New("audio: no format"))
			return
		}
		isFloat := wf.bits == 32
		if !(wf.bits == 32 || wf.bits == 16) || wf.channels < 1 {
			fail(errors.New("audio: unsupported format"))
			return
		}
		// shared mode, loopback, 100 ms buffer (units of 100 ns)
		if hr := com(client, 3, 0, 0x00020000, 1000000, 0, uintptr(unsafe.Pointer(wf)), 0); hr != 0 {
			fail(errors.New("audio: cannot start loopback"))
			return
		}
		if hr := com(client, 14, uintptr(unsafe.Pointer(&iidCapture)), uintptr(unsafe.Pointer(&capture))); hr != 0 {
			fail(errors.New("audio: no capture service"))
			return
		}
		if hr := com(client, 10); hr != 0 {
			fail(errors.New("audio: cannot start"))
			return
		}
		ch := int(wf.channels)
		bps := int(wf.bits / 8)
		reader := func() ([]byte, error) {
			var out []byte
			for {
				var n uint32
				if hr := com(capture, 5, uintptr(unsafe.Pointer(&n))); hr != 0 {
					return nil, errors.New("audio: lost")
				}
				if n == 0 {
					return out, nil
				}
				var data uintptr
				var frames, flags uint32
				var p1, p2 uint64
				if hr := com(capture, 3, uintptr(unsafe.Pointer(&data)), uintptr(unsafe.Pointer(&frames)), uintptr(unsafe.Pointer(&flags)),
					uintptr(unsafe.Pointer(&p1)), uintptr(unsafe.Pointer(&p2))); hr != 0 {
					return nil, errors.New("audio: lost")
				}
				for i := 0; i < int(frames); i++ {
					var l, r int16
					if flags&2 == 0 && data != 0 {
						base := data + uintptr(i*ch*bps)
						l = sample(base, isFloat)
						if ch > 1 {
							r = sample(base+uintptr(bps), isFloat)
						} else {
							r = l
						}
					}
					out = append(out, byte(l), byte(l>>8), byte(r), byte(r>>8))
				}
				com(capture, 4, uintptr(frames))
				if len(out) > 96000 {
					return out, nil
				}
			}
		}
		done <- result{rate: int(wf.rate), read: func() ([]byte, error) {
			resp := make(chan struct {
				b []byte
				e error
			}, 1)
			reqs <- func() {
				b, e := reader()
				resp <- struct {
					b []byte
					e error
				}{b, e}
			}
			x := <-resp
			return x.b, x.e
		}, close: func() { close(reqs) }}
		for f := range reqs {
			f()
			time.Sleep(8 * time.Millisecond)
		}
	}()
	r := <-done
	if r.err != nil {
		return 0, nil, func() {}, r.err
	}
	return r.rate, r.read, r.close, nil
}

func sample(p uintptr, isFloat bool) int16 {
	if isFloat {
		f := *(*float32)(unsafe.Pointer(p))
		if f > 1 {
			f = 1
		} else if f < -1 {
			f = -1
		}
		return int16(f * 32767)
	}
	return *(*int16)(unsafe.Pointer(p))
}
