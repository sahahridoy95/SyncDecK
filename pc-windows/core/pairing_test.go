package core

import (
	"path/filepath"
	"testing"
)

func TestForgetAndTwins(t *testing.T) {
	c, err := LoadConfigFrom(filepath.Join(t.TempDir(), "c.json"))
	if err != nil {
		t.Fatal(err)
	}
	_ = c.AddPeer(Peer{ID: "old", Name: "Redmi", Type: "phone", Token: "a"})
	_ = c.AddPeer(Peer{ID: "new", Name: "redmi", Type: "phone", Token: "b"})
	c.dropTwins(Peer{ID: "new", Name: "redmi", Type: "phone"})
	if c.IsPaired("old") || !c.IsPaired("new") {
		t.Fatal("older copy of the same device should be dropped, the new one kept")
	}
	_ = c.RemovePeer("new")
	if c.IsPaired("new") {
		t.Fatal("forget did not remove")
	}
}
