package core

import (
	"net"
	"net/http/httptest"
	"path/filepath"
	"strconv"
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
