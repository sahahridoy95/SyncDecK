package core

import (
	"os"
	"path/filepath"
	"testing"
	"time"
)

func TestTransferPauseCancel(t *testing.T) {
	tr := &Transfers{}
	x := tr.Add("a.bin", "p", "up", 100)
	if tr.Gate(x) != nil {
		t.Fatal("gate should pass")
	}
	tr.Control(x.ID, "pause")
	if tr.List()[0].Status != "paused" {
		t.Fatal("not paused")
	}
	done := make(chan error)
	go func() { done <- tr.Gate(x) }()
	select {
	case <-done:
		t.Fatal("gate returned while paused")
	case <-time.After(300 * time.Millisecond):
	}
	tr.Control(x.ID, "cancel")
	if err := <-done; err != errCancelled {
		t.Fatalf("want cancelled, got %v", err)
	}
	tr.Finish(x, errCancelled)
	if tr.List()[0].Status != "cancelled" {
		t.Fatal("status not cancelled")
	}
	tr.Control(x.ID, "clear")
	if len(tr.List()) != 0 {
		t.Fatal("not cleared")
	}
}

func TestConfigRestoresFromBackup(t *testing.T) {
	p := filepath.Join(t.TempDir(), "c.json")
	c, _ := LoadConfigFrom(p)
	id := c.DeviceID
	_ = c.AddPeer(Peer{ID: "x1", Name: "Phone", Type: "phone"}) // second save creates .bak
	if err := os.WriteFile(p, []byte("{broken"), 0o600); err != nil {
		t.Fatal(err)
	}
	c2, _ := LoadConfigFrom(p)
	if c2.DeviceID != id {
		t.Fatal("device id lost after corruption")
	}
}
