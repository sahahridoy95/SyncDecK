package core

import (
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestSaveText(t *testing.T) {
	cfg, _ := LoadConfigFrom(t.TempDir() + "/c.json")
	dir := t.TempDir()
	if err := cfg.AddShare(dir); err != nil {
		t.Fatal(err)
	}
	_ = os.WriteFile(filepath.Join(dir, "n.txt"), []byte("old"), 0o600)
	_ = os.WriteFile(filepath.Join(dir, "a.exe"), []byte("x"), 0o600)
	a := New(cfg, 0, 0)
	save := func(p string) int {
		w := httptest.NewRecorder()
		a.uiSaveText(w, httptest.NewRequest("POST", "/ui/savetext", strings.NewReader(`{"share":"0","path":"`+p+`","text":"new"}`)))
		return w.Code
	}
	if save("a.exe") != 404 || save("n.txt") != 200 {
		t.Fatal("only text files may be saved")
	}
	now, _ := os.ReadFile(filepath.Join(dir, "n.txt"))
	old, _ := os.ReadFile(filepath.Join(dir, "n.txt.bak"))
	if string(now) != "new" || string(old) != "old" {
		t.Fatal("save or backup wrong")
	}
}
