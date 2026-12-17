package core

import (
	"os"
	"path/filepath"
	"strings"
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

func TestJunkScanKeepsFolders(t *testing.T) {
	d := t.TempDir()
	old := filepath.Join(d, "old.tmp")
	_ = os.WriteFile(old, []byte("12345"), 0o600)
	_ = os.WriteFile(filepath.Join(d, "new.tmp"), []byte("1"), 0o600)
	_ = os.Mkdir(filepath.Join(d, "sub"), 0o700)
	past := time.Now().Add(-72 * time.Hour)
	_ = os.Chtimes(old, past, past)
	_ = os.Chtimes(filepath.Join(d, "sub"), past, past)
	files, total := scanJunk(d, 48*time.Hour)
	if len(files) != 1 || total != 5 {
		t.Fatalf("want only old.tmp, got %v", files)
	}
}

func TestPeerStyle(t *testing.T) {
	c, _ := LoadConfigFrom(filepath.Join(t.TempDir(), "c.json"))
	_ = c.AddPeer(Peer{ID: "p1", Name: "Phone", Type: "phone"})
	if !c.SetPeerStyle("p1", "  Ma's phone ", "#22C55E") || c.Peers["p1"].Nick != "Ma's phone" || c.Peers["p1"].Color != "#22C55E" {
		t.Fatal("style not saved")
	}
	c.SetPeerStyle("p1", "", "red; bad")
	if c.Peers["p1"].Color != "" {
		t.Fatal("bad colour accepted")
	}
	if c.SetPeerStyle("nope", "x", "") {
		t.Fatal("unknown peer accepted")
	}
}

func TestZipFolderAndPins(t *testing.T) {
	d := filepath.Join(t.TempDir(), "photos")
	_ = os.MkdirAll(filepath.Join(d, "a"), 0o700)
	_ = os.WriteFile(filepath.Join(d, "a", "x.txt"), []byte(strings.Repeat("hello ", 1000)), 0o600)
	z, err := zipFolder(d)
	if err != nil {
		t.Fatal(err)
	}
	defer os.Remove(z)
	st, _ := os.Stat(z)
	if st.Size() == 0 || st.Size() > 1000 {
		t.Fatalf("zip size %d not compressed", st.Size())
	}
	c, _ := LoadConfigFrom(filepath.Join(t.TempDir(), "c.json"))
	c.AddPin("one")
	c.AddPin("two")
	c.AddPin("one")
	if p := c.PinList(); len(p) != 2 || p[0] != "one" {
		t.Fatalf("pins %v", p)
	}
	c.DelPin(0)
	if p := c.PinList(); len(p) != 1 || p[0] != "two" {
		t.Fatalf("after delete %v", p)
	}
}

func TestFirstJPEG(t *testing.T) {
	stream := []byte("--frame\r\nContent-Type: image/jpeg\r\n\r\n")
	stream = append(stream, 0xFF, 0xD8, 1, 2, 3, 0xFF, 0xD9)
	stream = append(stream, []byte("\r\n--frame\r\n")...)
	if got := firstJPEG(stream[:len(stream)-9]); len(got) != 7 {
		t.Fatalf("got %v", got)
	}
	if firstJPEG([]byte{0xFF, 0xD8, 1}) != nil {
		t.Fatal("incomplete picture accepted")
	}
}
