package core

import (
	"os"
	"path/filepath"
	"testing"
	"time"
)

func TestRoutineRules(t *testing.T) {
	var b routineBox
	if b.put(Routine{Name: "x", Steps: []Step{{Do: "link", Dev: "a", Arg: "file:///x"}}}, "") == nil {
		t.Fatal("bad link accepted")
	}
	if err := b.put(Routine{Name: "x", Steps: []Step{{Do: "backup"}}}, ""); err != nil {
		t.Fatal(err)
	}
	now := time.Date(2026, 1, 1, 7, 30, 5, 0, time.Local)
	st := map[string]string{}
	on := false
	online := func(string) bool { return on }
	tm := Routine{ID: "t", When: "time", Arg: "07:30"}
	if !due(tm, now, online, -1, st) || due(tm, now, online, -1, st) {
		t.Fatal("time runs once a day")
	}
	ar := Routine{ID: "a", When: "arrive"}
	if due(ar, now, online, -1, st) {
		t.Fatal("arrive")
	}
	on = true
	if !due(ar, now, online, -1, st) || due(ar, now, online, -1, st) {
		t.Fatal("arrive once")
	}
	dk := Routine{ID: "d", When: "disk", Arg: "10"}
	if !due(dk, now, online, 5, st) || due(dk, now, online, 5, st) || due(dk, now, online, -1, st) {
		t.Fatal("disk")
	}
}

func TestLibraryScan(t *testing.T) {
	d := t.TempDir()
	for _, n := range []string{"a.mp4", "b.JPG", "c.bin"} {
		os.WriteFile(filepath.Join(d, n), []byte("x"), 0o644)
	}
	if got := scanLibrary([]string{d}); len(got) != 2 {
		t.Fatal(got)
	}
}
