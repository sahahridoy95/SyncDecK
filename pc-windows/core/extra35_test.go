package core

import (
	"testing"
	"time"
)

func TestOldReminderNotPushed(t *testing.T) {
	cfg, _ := LoadConfigFrom(t.TempDir() + "/c.json")
	a := New(cfg, 0, 0)
	a.Board.Apply(boardOp{Op: "add", Kind: "remind", Text: "new", At: time.Now().Unix()}, "x")
	a.Board.Apply(boardOp{Op: "add", Kind: "remind", Text: "old", At: 5}, "x")
	sent := map[string]bool{}
	a.pushDue(sent, time.Now(), func(Device, string) {})
	if len(sent) != 1 || a.Board.Apply(boardOp{Op: "add", Kind: "shop", Text: "y"}, "x") {
		t.Fatal(len(sent))
	}
}
