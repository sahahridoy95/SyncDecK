package core

import "testing"

func TestPanicLocksDevicesAndLinks(t *testing.T) {
	app, _, _ := mk(t, "P")
	_ = app.Cfg.AddPeer(Peer{ID: "a", Name: "a", Type: "phone", Token: "t"})
	app.newLink("drop", "", 30, 5)
	app.Panic()
	if app.Cfg.PeerLevel("a") != LevelView {
		t.Fatal("device not locked")
	}
	if len(app.links) != 0 {
		t.Fatal("links must be cleared")
	}
	app.newLink("drop", "", 30, 5) // must still work afterwards
}
