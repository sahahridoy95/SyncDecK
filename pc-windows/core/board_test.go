package core

import (
	"archive/zip"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"
	"time"
)

func TestBoard(t *testing.T) {
	p := filepath.Join(t.TempDir(), "b.json")
	b := &Board{path: p}
	if b.Apply(boardOp{Op: "add", Kind: "bad", Text: "x"}, "me") || b.Apply(boardOp{Op: "add", Kind: "remind", Text: "x"}, "me") {
		t.Fatal("bad item accepted")
	}
	if !b.Apply(boardOp{Op: "add", Kind: "remind", Text: "milk", At: 5}, "me") || len(b.Due(time.Now())) != 1 {
		t.Fatal("reminder")
	}
	b2 := &Board{path: p}
	l := b2.List()
	if len(l) != 1 || !b2.Apply(boardOp{Op: "toggle", ID: l[0].ID}, "") || len(b2.Due(time.Now())) != 0 {
		t.Fatal("reload or toggle")
	}
	if !b2.Apply(boardOp{Op: "del", ID: l[0].ID}, "") || len(b2.List()) != 0 {
		t.Fatal("delete")
	}
}

func TestBackupKeepsNewest(t *testing.T) {
	src := t.TempDir()
	out := filepath.Join(src, "Backups") // inside the source: must not be packed into itself
	os.WriteFile(filepath.Join(src, "a.txt"), []byte("hi"), 0o644)
	var last string
	for i := 0; i < 7; i++ {
		var err error
		if last, err = makeBackup(src, out, time.Date(2026, 1, 1+i, 0, 0, 0, 0, time.UTC)); err != nil {
			t.Fatal(err)
		}
	}
	ents, _ := os.ReadDir(out)
	if len(ents) != backupKeep {
		t.Fatal("kept", len(ents))
	}
	z, err := zip.OpenReader(last)
	if err != nil {
		t.Fatal(err)
	}
	defer z.Close()
	if len(z.File) != 1 || z.File[0].Name != "a.txt" {
		t.Fatal("wrong content", len(z.File))
	}
}

func TestFetchLink(t *testing.T) {
	s := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { w.Write([]byte("data")) }))
	defer s.Close()
	d := t.TempDir()
	n, err := fetchLink(s.Client(), s.URL+"/x/..%5C..%5Cevil.txt", d)
	if err != nil || filepath.Base(n) != n {
		t.Fatal(n, err)
	}
	if _, err := os.Stat(filepath.Join(d, n)); err != nil {
		t.Fatal(err)
	}
	if _, err := fetchLink(s.Client(), "file:///etc/passwd", d); err == nil {
		t.Fatal("file address accepted")
	}
}
