package core

import (
	"errors"
	"net"
	"os"
	"path"
	"path/filepath"
	"strings"
)

// vfs shows all shared folders as top-level folders of one virtual drive: "/Photos/2024/a.jpg".
// A path can never leave a shared folder, and the top level itself is never writable.
type vfs struct{ cfg *Config }

type vroot struct{ Name, Path string }

func (v vfs) roots() []vroot {
	seen := map[string]int{}
	var out []vroot
	v.cfg.mu.Lock()
	defer v.cfg.mu.Unlock()
	for _, p := range v.cfg.Shares {
		n := filepath.Base(p)
		if n == "" || n == "." || n == string(filepath.Separator) {
			n = "Share"
		}
		n = strings.Map(func(r rune) rune {
			if strings.ContainsRune(`/\:*?"<>|`, r) {
				return '_'
			}
			return r
		}, n)
		seen[n]++
		if seen[n] > 1 {
			n = n + " (" + string(rune('0'+seen[n])) + ")"
		}
		out = append(out, vroot{n, p})
	}
	return out
}

var errNoSuch = errors.New("no such file")

// resolve returns the real path for a virtual path. top is true for "/" itself.
func (v vfs) resolve(vp string) (real string, top bool, err error) {
	clean := path.Clean("/" + strings.ReplaceAll(vp, "\\", "/"))
	if clean == "/" {
		return "", true, nil
	}
	parts := strings.SplitN(strings.TrimPrefix(clean, "/"), "/", 2)
	for _, r := range v.roots() {
		if r.Name == parts[0] {
			if len(parts) == 1 {
				return r.Path, false, nil
			}
			return filepath.Join(r.Path, filepath.FromSlash(parts[1])), false, nil
		}
	}
	return "", false, errNoSuch
}

// isShareRoot is true for "/Photos" (the folder that is shared itself): it cannot be renamed or deleted.
func (v vfs) isShareRoot(vp string) bool {
	clean := path.Clean("/" + strings.ReplaceAll(vp, "\\", "/"))
	return strings.Count(clean, "/") == 1 && clean != "/"
}

// localIPFor returns this PC's address on the network that reaches `peer`.
func localIPFor(peer net.IP) net.IP {
	if peer != nil && !peer.IsLoopback() {
		if c, err := net.Dial("udp4", net.JoinHostPort(peer.String(), "9")); err == nil {
			defer c.Close()
			if a, ok := c.LocalAddr().(*net.UDPAddr); ok {
				return a.IP
			}
		}
	}
	return localIP()
}

func localIP() net.IP {
	if c, err := net.Dial("udp4", "192.0.2.1:9"); err == nil {
		defer c.Close()
		if a, ok := c.LocalAddr().(*net.UDPAddr); ok {
			return a.IP
		}
	}
	ifs, _ := net.InterfaceAddrs()
	for _, a := range ifs {
		if n, ok := a.(*net.IPNet); ok && !n.IP.IsLoopback() && n.IP.To4() != nil {
			return n.IP
		}
	}
	return net.IPv4(127, 0, 0, 1)
}

func fileExists(p string) bool { _, err := os.Stat(p); return err == nil }
