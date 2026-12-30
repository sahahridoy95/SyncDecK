//go:build windows

package core

import (
	"bytes"
	"encoding/base64"
	"errors"
	"image"
	"image/jpeg"
	"os"
	"os/exec"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"sync/atomic"
	"syscall"
	"time"
	"unicode/utf16"
	"unsafe"
)

var (
	user32   = syscall.NewLazyDLL("user32.dll")
	gdi32    = syscall.NewLazyDLL("gdi32.dll")
	kernel32 = syscall.NewLazyDLL("kernel32.dll")

	pSendInput     = user32.NewProc("SendInput")
	pGetSystemMetr = user32.NewProc("GetSystemMetrics")
	pGetCursorPos  = user32.NewProc("GetCursorPos")
	pSetDPIAware   = user32.NewProc("SetProcessDPIAware")
	pGetDC         = user32.NewProc("GetDC")
	pReleaseDC     = user32.NewProc("ReleaseDC")
	pPostMessage   = user32.NewProc("PostMessageW")
	pOpenClip      = user32.NewProc("OpenClipboard")
	pCloseClip     = user32.NewProc("CloseClipboard")
	pEmptyClip     = user32.NewProc("EmptyClipboard")
	pGetClipData   = user32.NewProc("GetClipboardData")
	pSetClipData   = user32.NewProc("SetClipboardData")
	pCreateCDC     = gdi32.NewProc("CreateCompatibleDC")
	pCreateCBmp    = gdi32.NewProc("CreateCompatibleBitmap")
	pSelectObj     = gdi32.NewProc("SelectObject")
	pBitBlt        = gdi32.NewProc("BitBlt")
	pGetDIBits     = gdi32.NewProc("GetDIBits")
	pDeleteObj     = gdi32.NewProc("DeleteObject")
	pDeleteDC      = gdi32.NewProc("DeleteDC")
	pGlobalAlloc   = kernel32.NewProc("GlobalAlloc")
	pGlobalLock    = kernel32.NewProc("GlobalLock")
	pGlobalUnlock  = kernel32.NewProc("GlobalUnlock")
)

func init() { pSetDPIAware.Call() }

// ---------- keyboard and mouse (SendInput) ----------

type kbdInput struct {
	vk, scan uint16
	flags    uint32
	time     uint32
	extra    uintptr
}
type inputKB struct {
	typ uint32
	_   uint32
	ki  kbdInput
	_   [8]byte
}
type mouseInput struct {
	dx, dy int32
	data   uint32
	flags  uint32
	time   uint32
	extra  uintptr
}
type inputMouse struct {
	typ uint32
	_   uint32
	mi  mouseInput
}

func sendKB(vk uint16, scan uint16, flags uint32) {
	in := inputKB{typ: 1, ki: kbdInput{vk: vk, scan: scan, flags: flags}}
	pSendInput.Call(1, uintptr(unsafe.Pointer(&in)), unsafe.Sizeof(in))
}

func sendMouse(dx, dy int32, data, flags uint32) {
	in := inputMouse{typ: 0, mi: mouseInput{dx: dx, dy: dy, data: data, flags: flags}}
	pSendInput.Call(1, uintptr(unsafe.Pointer(&in)), unsafe.Sizeof(in))
}

var vkNames = map[string]uint16{
	"enter": 0x0D, "esc": 0x1B, "backspace": 0x08, "tab": 0x09, "space": 0x20,
	"left": 0x25, "up": 0x26, "right": 0x27, "down": 0x28,
	"home": 0x24, "end": 0x23, "pgup": 0x21, "pgdn": 0x22, "delete": 0x2E, "insert": 0x2D,
	"shift": 0x10, "ctrl": 0x11, "alt": 0x12, "win": 0x5B,
	"playpause": 0xB3, "next": 0xB0, "prev": 0xB1, "stop": 0xB2,
	"volup": 0xAF, "voldown": 0xAE, "mute": 0xAD,
}

func vkOf(name string) (uint16, bool) {
	name = strings.ToLower(name)
	if v, ok := vkNames[name]; ok {
		return v, true
	}
	if len(name) == 1 {
		c := name[0]
		if c >= 'a' && c <= 'z' {
			return uint16(c-'a') + 'A', true
		}
		if c >= '0' && c <= '9' {
			return uint16(c), true
		}
	}
	if len(name) >= 2 && name[0] == 'f' {
		if n, err := strconv.Atoi(name[1:]); err == nil && n >= 1 && n <= 12 {
			return uint16(0x70 + n - 1), true
		}
	}
	return 0, false
}

func isExtended(vk uint16) bool {
	switch vk {
	case 0x25, 0x26, 0x27, 0x28, 0x24, 0x23, 0x21, 0x22, 0x2E, 0x2D, 0x5B:
		return true
	}
	return vk >= 0xAD && vk <= 0xB3
}

func osKey(name string, down bool) {
	vk, ok := vkOf(name)
	if !ok {
		return
	}
	var f uint32
	if !down {
		f |= 0x0002 // KEYEVENTF_KEYUP
	}
	if isExtended(vk) {
		f |= 0x0001
	}
	sendKB(vk, 0, f)
}

func osText(s string) {
	for _, u := range utf16.Encode([]rune(s)) {
		sendKB(0, u, 0x0004)        // KEYEVENTF_UNICODE
		sendKB(0, u, 0x0004|0x0002) // key up
	}
}

func osMouseMove(dx, dy int) { sendMouse(int32(dx), int32(dy), 0, 0x0001) }

func osMouseButton(b string, down bool) {
	var f uint32
	switch b {
	case "r":
		f = 0x0008
	case "m":
		f = 0x0020
	default:
		f = 0x0002
	}
	if !down {
		f <<= 1
	}
	sendMouse(0, 0, 0, f)
}

// osMouseAbs moves the pointer to a spot given as 0..1 of the screen.
func osMouseAbs(x, y float64) {
	sendMouse(int32(clampF(x)*65535), int32(clampF(y)*65535), 0, 0x8001)
}

func clampF(v float64) float64 {
	if v < 0 {
		return 0
	}
	if v > 1 {
		return 1
	}
	return v
}

func osScroll(dy int) { sendMouse(0, 0, uint32(int32(-dy*120)), 0x0800) }

func osMedia(k string) {
	switch k {
	case "playpause", "next", "prev", "stop":
		osKey(k, true)
		osKey(k, false)
	}
}

func osVolume(d int) {
	name := "volup"
	if d < 0 {
		name, d = "voldown", -d
	}
	if d == 0 {
		name, d = "mute", 1
	}
	for i := 0; i < d && i < 50; i++ {
		osKey(name, true)
		osKey(name, false)
	}
}

// ---------- brightness, power ----------

func psRun(script string) (string, error) {
	c := exec.Command("powershell", "-NoProfile", "-NonInteractive", "-Command", script)
	c.SysProcAttr = &syscall.SysProcAttr{HideWindow: true}
	out, err := c.Output()
	return strings.TrimSpace(string(out)), err
}

func osBrightnessGet() (int, bool) {
	out, err := psRun("(Get-CimInstance -Namespace root/WMI -ClassName WmiMonitorBrightness).CurrentBrightness")
	f := strings.Fields(out)
	if err != nil || len(f) == 0 {
		return 0, false
	}
	n, err := strconv.Atoi(f[0])
	return n, err == nil
}

func osBrightnessSet(n int) bool {
	n = clamp(n, 0, 100)
	_, err := psRun("(Get-CimInstance -Namespace root/WMI -ClassName WmiMonitorBrightnessMethods).WmiSetBrightness(1," + strconv.Itoa(n) + ")")
	return err == nil
}

func hidden(name string, args ...string) {
	c := exec.Command(name, args...)
	c.SysProcAttr = &syscall.SysProcAttr{HideWindow: true}
	_ = c.Start()
}

// osOpenURL opens a web address in the default browser.
func osOpenURL(u string) bool {
	hidden("rundll32.exe", "url.dll,FileProtocolHandler", u)
	return true
}

func osPower(k string) {
	switch k {
	case "lock":
		hidden("rundll32.exe", "user32.dll,LockWorkStation")
	case "sleep":
		hidden("rundll32.exe", "powrprof.dll,SetSuspendState", "0,1,0")
	case "screenoff":
		pPostMessage.Call(0xFFFF, 0x0112, 0xF170, 2)
	case "shutdown":
		hidden("shutdown.exe", "/s", "/t", "10")
	case "restart":
		hidden("shutdown.exe", "/r", "/t", "10")
	case "cancel":
		hidden("shutdown.exe", "/a")
	}
}

// ---------- clipboard (Unicode text) ----------

func osClipGet() string {
	if r, _, _ := pOpenClip.Call(0); r == 0 {
		return ""
	}
	defer pCloseClip.Call()
	h, _, _ := pGetClipData.Call(13)
	if h == 0 {
		return ""
	}
	p, _, _ := pGlobalLock.Call(h)
	if p == 0 {
		return ""
	}
	defer pGlobalUnlock.Call(h)
	var u []uint16
	for i := uintptr(0); i < 1<<20; i += 2 {
		c := *(*uint16)(unsafe.Pointer(p + i))
		if c == 0 {
			break
		}
		u = append(u, c)
	}
	return string(utf16.Decode(u))
}

func osClipSet(s string) {
	u := utf16.Encode([]rune(s))
	u = append(u, 0)
	if r, _, _ := pOpenClip.Call(0); r == 0 {
		return
	}
	defer pCloseClip.Call()
	pEmptyClip.Call()
	h, _, _ := pGlobalAlloc.Call(0x0002, uintptr(len(u)*2))
	if h == 0 {
		return
	}
	p, _, _ := pGlobalLock.Call(h)
	if p == 0 {
		return
	}
	for i, c := range u {
		*(*uint16)(unsafe.Pointer(p + uintptr(i)*2)) = c
	}
	pGlobalUnlock.Call(h)
	pSetClipData.Call(13, h)
}

// ---------- apps (Start menu shortcuts) ----------

func startMenuRoots() []string {
	return []string{
		filepath.Join(os.Getenv("ProgramData"), `Microsoft\Windows\Start Menu\Programs`),
		filepath.Join(os.Getenv("APPDATA"), `Microsoft\Windows\Start Menu\Programs`),
	}
}

func osApps() []AppEntry {
	seen := map[string]bool{}
	out := []AppEntry{}
	for _, root := range startMenuRoots() {
		root := root
		_ = filepath.Walk(root, func(p string, fi os.FileInfo, err error) error {
			if err != nil || fi.IsDir() || !strings.EqualFold(filepath.Ext(p), ".lnk") {
				return nil
			}
			name := strings.TrimSuffix(fi.Name(), filepath.Ext(fi.Name()))
			low := strings.ToLower(name)
			if seen[low] || strings.Contains(low, "uninstall") {
				return nil
			}
			seen[low] = true
			rel, _ := filepath.Rel(root, p)
			out = append(out, AppEntry{ID: base64.RawURLEncoding.EncodeToString([]byte(root + "|" + rel)), Name: name})
			return nil
		})
	}
	sort.Slice(out, func(i, j int) bool { return strings.ToLower(out[i].Name) < strings.ToLower(out[j].Name) })
	if len(out) > 300 {
		out = out[:300]
	}
	return out
}

func osLaunch(id string) error {
	raw, err := base64.RawURLEncoding.DecodeString(id)
	if err != nil {
		return err
	}
	parts := strings.SplitN(string(raw), "|", 2)
	if len(parts) != 2 || strings.Contains(parts[1], "..") {
		return errors.New("bad id")
	}
	// Only shortcuts that live inside the Start menu folders can be opened.
	ok := false
	for _, r := range startMenuRoots() {
		if strings.EqualFold(parts[0], r) {
			ok = true
		}
	}
	if !ok {
		return errors.New("not allowed")
	}
	hidden("cmd.exe", "/c", "start", "", filepath.Join(parts[0], parts[1]))
	return nil
}

// ---------- screen capture (GDI) ----------

type bmpHeader struct {
	size          uint32
	width, height int32
	planes, bits  uint16
	compression   uint32
	sizeImage     uint32
	xpm, ypm      int32
	used, imp     uint32
}

func osScreenJPEG(maxW, quality int) ([]byte, error) {
	w, _, _ := pGetSystemMetr.Call(0)
	h, _, _ := pGetSystemMetr.Call(1)
	if w == 0 || h == 0 {
		return nil, errors.New("no screen")
	}
	sdc, _, _ := pGetDC.Call(0)
	if sdc == 0 {
		return nil, errors.New("no dc")
	}
	defer pReleaseDC.Call(0, sdc)
	mdc, _, _ := pCreateCDC.Call(sdc)
	defer pDeleteDC.Call(mdc)
	bmp, _, _ := pCreateCBmp.Call(sdc, w, h)
	defer pDeleteObj.Call(bmp)
	old, _, _ := pSelectObj.Call(mdc, bmp)
	defer pSelectObj.Call(mdc, old)
	if r, _, _ := pBitBlt.Call(mdc, 0, 0, w, h, sdc, 0, 0, 0x40CC0020); r == 0 {
		return nil, errors.New("capture failed")
	}
	px := make([]byte, int(w)*int(h)*4)
	bi := bmpHeader{size: 40, width: int32(w), height: -int32(h), planes: 1, bits: 32}
	if r, _, _ := pGetDIBits.Call(mdc, bmp, 0, h, uintptr(unsafe.Pointer(&px[0])), uintptr(unsafe.Pointer(&bi)), 0); r == 0 {
		return nil, errors.New("read failed")
	}
	step := 1
	for int(w)/step > maxW {
		step++
	}
	ow, oh := int(w)/step, int(h)/step
	img := image.NewRGBA(image.Rect(0, 0, ow, oh))
	for y := 0; y < oh; y++ {
		for x := 0; x < ow; x++ {
			s := ((y*step)*int(w) + x*step) * 4
			d := img.PixOffset(x, y)
			img.Pix[d], img.Pix[d+1], img.Pix[d+2], img.Pix[d+3] = px[s+2], px[s+1], px[s], 255
		}
	}
	var pt struct{ X, Y int32 }
	if r, _, _ := pGetCursorPos.Call(uintptr(unsafe.Pointer(&pt))); r != 0 {
		drawPointer(img, int(pt.X)/step, int(pt.Y)/step) // the capture itself has no mouse pointer
	}
	var buf bytes.Buffer
	if err := jpeg.Encode(&buf, img, &jpeg.Options{Quality: quality}); err != nil {
		return nil, err
	}
	return buf.Bytes(), nil
}

// osTasks lists programs that have a window open (name and id), like a simple Task Manager.
func osTasks() []map[string]string {
	out, err := psRun("Get-Process | Where-Object { $_.MainWindowTitle } | ForEach-Object { \"$($_.Id)|$($_.ProcessName)|$($_.MainWindowTitle)\" }")
	list := []map[string]string{}
	if err != nil {
		return list
	}
	for _, line := range strings.Split(out, "\n") {
		p := strings.SplitN(strings.TrimSpace(line), "|", 3)
		if len(p) == 3 {
			list = append(list, map[string]string{"id": p[0], "name": p[1], "title": p[2]})
		}
	}
	return list
}

// osKill asks a program to close (like pressing its X button).
func osKill(id string) bool {
	if _, err := strconv.Atoi(id); err != nil {
		return false
	}
	_, err := psRun("(Get-Process -Id " + id + ").CloseMainWindow() | Out-Null")
	return err == nil
}

// osWindow brings a program's window forward, hides it to the taskbar or fills the screen with it.
func osWindow(id, what string) bool {
	pid, err := strconv.Atoi(id)
	show, ok := map[string]string{"front": "9", "min": "6", "max": "3"}[what]
	if err != nil || pid <= 0 || !ok {
		return false
	}
	script := `Add-Type -Name W -Namespace S -MemberDefinition '[DllImport("user32.dll")] public static extern bool ShowWindowAsync(System.IntPtr h, int c); [DllImport("user32.dll")] public static extern bool SetForegroundWindow(System.IntPtr h);'
$h = (Get-Process -Id ` + strconv.Itoa(pid) + `).MainWindowHandle
[S.W]::ShowWindowAsync($h, ` + show + `) | Out-Null`
	if what != "min" {
		script += "\n[S.W]::SetForegroundWindow($h) | Out-Null"
	}
	_, err = psRun(script)
	return err == nil
}

var (
	pMessageBox  = user32.NewProc("MessageBoxW")
	pMessageBeep = user32.NewProc("MessageBeep")
)

// osRing makes the PC beep for a few seconds so it can be found.
func osRing() {
	for i := 0; i < 8; i++ {
		_, _, _ = pMessageBeep.Call(0x30)
		time.Sleep(600 * time.Millisecond)
	}
}

// messageOpen keeps at most one message window on screen.
var messageOpen atomic.Bool

func osMessage(s string) {
	text, err := syscall.UTF16PtrFromString(s)
	title, _ := syscall.UTF16PtrFromString("SyncDecK")
	if err != nil || !messageOpen.CompareAndSwap(false, true) {
		return
	}
	defer messageOpen.Store(false)
	// information icon, stay on top
	_, _, _ = pMessageBox.Call(0, uintptr(unsafe.Pointer(text)), uintptr(unsafe.Pointer(title)), 0x40|0x40000)
}

// osRunInstaller starts the Setup program quietly; it closes this app, installs and starts it again.
func osRunInstaller(path string) error {
	c := exec.Command(path, "/VERYSILENT", "/SUPPRESSMSGBOXES", "/CLOSEAPPLICATIONS", "/RESTARTAPPLICATIONS")
	c.SysProcAttr = &syscall.SysProcAttr{HideWindow: true}
	return c.Start()
}
