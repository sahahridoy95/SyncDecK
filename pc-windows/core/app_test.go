package core

import (
	"encoding/json"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"testing"
	"time"
)

func mk(t *testing.T, name string) (*App, *httptest.Server, Device) {
	cfg, err := LoadConfigFrom(filepath.Join(t.TempDir(), "c.json"))
	if err != nil {
		t.Fatal(err)
	}
	cfg.DeviceName = name
	a := New(cfg, 0, 0)
	a.Self.Name = name
	srv := httptest.NewServer(a.Handler())
	t.Cleanup(srv.Close)
	host, port, _ := net.SplitHostPort(srv.Listener.Addr().String())
	p, _ := strconv.Atoi(port)
	return a, srv, Device{ID: a.Self.ID, Name: name, Type: "pc", IP: host, Port: p, LastSeen: time.Now()}
}

func TestPairing(t *testing.T) {
	a, _, _ := mk(t, "A")
	b, _, devB := mk(t, "B")
	if err := a.RequestPair(devB); err != nil {
		t.Fatal(err)
	}
	code, from, ok := b.PendingCode()
	if !ok || len(code) != 6 || from != "A" {
		t.Fatalf("bad pending %q %q %v", code, from, ok)
	}
	if err := a.ConfirmPair(devB, "000000"); err == nil && code != "000000" {
		t.Fatal("wrong code accepted")
	}
	if err := a.ConfirmPair(devB, code); err != nil {
		t.Fatal(err)
	}
	if !a.Cfg.IsPaired(b.Self.ID) || !b.Cfg.IsPaired(a.Self.ID) {
		t.Fatal("both sides must save each other")
	}
	if a.Cfg.Peers[b.Self.ID].Token != b.Cfg.Peers[a.Self.ID].Token {
		t.Fatal("tokens differ")
	}
}

func TestLockoutAfterAttempts(t *testing.T) {
	a, _, _ := mk(t, "A")
	b, _, devB := mk(t, "B")
	_ = a.RequestPair(devB)
	code, _, _ := b.PendingCode()
	for i := 0; i < pairMaxAttempts; i++ {
		_ = a.ConfirmPair(devB, "bad"+strconv.Itoa(i))
	}
	if err := a.ConfirmPair(devB, code); err == nil {
		t.Fatal("correct code must be rejected after too many attempts")
	}
}

func TestDiscoveryLoopback(t *testing.T) {
	d1 := NewDiscovery(Self{ID: "one", Name: "One", Type: "pc"}, 45999, 1)
	if err := d1.Start(); err != nil {
		t.Skip("udp unavailable:", err)
	}
	defer d1.Stop()
	d2 := NewDiscovery(Self{ID: "two", Name: "Two", Type: "phone"}, 45999, 2)
	// second socket on same port isn't possible; feed beacon via d1's socket instead
	_ = d2
	conn, _ := net.Dial("udp4", "127.0.0.1:45999")
	conn.Write([]byte(`{"t":"hello","v":1,"id":"two","name":"Two","type":"phone","port":2}`))
	time.Sleep(300 * time.Millisecond)
	if _, ok := d1.Find("two"); !ok {
		t.Fatal("device not discovered")
	}
}

func TestIcon(t *testing.T) {
	if len(IconICO()) < 100 {
		t.Fatal("icon empty")
	}
}

func TestFilesRangeAndSafety(t *testing.T) {
	a, srv, devA := mk(t, "A")
	b, _, _ := mk(t, "B")
	dir := t.TempDir()
	os.WriteFile(filepath.Join(dir, "v.bin"), []byte("0123456789"), 0o644)
	a.Cfg.AddShare(dir)
	// pair b -> a
	if err := b.RequestPair(devA); err != nil {
		t.Fatal(err)
	}
	code, _, _ := a.PendingCode()
	if err := b.ConfirmPair(devA, code); err != nil {
		t.Fatal(err)
	}
	get := func(path string, hdr map[string]string) *http.Response {
		req, _ := b.authReq("GET", srv.URL+path, nil, devA)
		for k, v := range hdr {
			req.Header.Set(k, v)
		}
		resp, err := http.DefaultClient.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		return resp
	}
	r := get("/api/file?share=0&path=v.bin", map[string]string{"Range": "bytes=2-5"})
	body, _ := io.ReadAll(r.Body)
	if r.StatusCode != 206 || string(body) != "2345" {
		t.Fatalf("range failed: %d %q", r.StatusCode, body)
	}
	if r := get("/api/file?share=0&path=../../etc/passwd", nil); r.StatusCode != 404 {
		t.Fatalf("path escape not blocked: %d", r.StatusCode)
	}
	resp, _ := http.Get(srv.URL + "/api/list?share=0")
	if resp.StatusCode != 401 {
		t.Fatalf("unauthenticated access allowed: %d", resp.StatusCode)
	}
	// upload from b to a
	up, _ := http.NewRequest("PUT", srv.URL+"/api/upload?name=t.txt", strings.NewReader("hello"))
	up.Header.Set("X-Peer-Id", b.Self.ID)
	up.Header.Set("X-Token", b.Cfg.PeerToken(a.Self.ID))
	ur, err := http.DefaultClient.Do(up)
	if err != nil || ur.StatusCode != 200 {
		t.Fatalf("upload failed %v %v", err, ur)
	}
}

func TestQuietWindow(t *testing.T) {
	at := func(h, m int) time.Time { return time.Date(2026, 1, 1, h, m, 0, 0, time.Local) }
	if !inWindow(at(23, 30), "23:00", "07:00") || !inWindow(at(3, 0), "23:00", "07:00") {
		t.Fatal("night should be inside")
	}
	if inWindow(at(12, 0), "23:00", "07:00") || inWindow(at(7, 0), "23:00", "07:00") {
		t.Fatal("day should be outside")
	}
	if inWindow(at(12, 0), "bad", "07:00") {
		t.Fatal("bad times must not block")
	}
}

func TestCtlNeedsPairingAndWorks(t *testing.T) {
	app, srv, _ := mk(t, "C")
	r, _ := http.Post(srv.URL+"/api/ctl", "application/json", strings.NewReader(`{"a":"state"}`))
	if r.StatusCode != 401 {
		t.Fatalf("want 401 got %d", r.StatusCode)
	}
	_ = app.Cfg.AddPeer(Peer{ID: "p1", Name: "x", Type: "phone", Token: "tok"})
	req, _ := http.NewRequest("POST", srv.URL+"/api/ctl", strings.NewReader(`{"a":"clip.set","s":"hello"}`))
	req.Header.Set("X-Peer-Id", "p1")
	req.Header.Set("X-Token", "tok")
	r, _ = http.DefaultClient.Do(req)
	if r.StatusCode != 200 {
		t.Fatalf("clip.set %d", r.StatusCode)
	}
	req, _ = http.NewRequest("POST", srv.URL+"/api/ctl", strings.NewReader(`{"a":"clip.get"}`))
	req.Header.Set("X-Peer-Id", "p1")
	req.Header.Set("X-Token", "tok")
	r, _ = http.DefaultClient.Do(req)
	var out map[string]any
	_ = json.NewDecoder(r.Body).Decode(&out)
	if out["text"] != "hello" {
		t.Fatalf("clip %v", out)
	}
	_ = app.Cfg.Update(func(c *Config) { c.Paused = true })
	req, _ = http.NewRequest("POST", srv.URL+"/api/ctl", strings.NewReader(`{"a":"state"}`))
	req.Header.Set("X-Peer-Id", "p1")
	req.Header.Set("X-Token", "tok")
	r, _ = http.DefaultClient.Do(req)
	if r.StatusCode != 503 {
		t.Fatalf("paused want 503 got %d", r.StatusCode)
	}
}
