package core

import (
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestPhotoAway(t *testing.T) {
	cfg, _ := LoadConfigFrom(t.TempDir() + "/c.json")
	dir := t.TempDir()
	if err := cfg.AddShare(dir); err != nil {
		t.Fatal(err)
	}
	for _, n := range []string{"a.jpg", "notes.bin"} {
		if err := os.WriteFile(filepath.Join(dir, n), []byte("x"), 0o600); err != nil {
			t.Fatal(err)
		}
	}
	a := New(cfg, 0, 0)
	away := func(path string) int {
		w := httptest.NewRecorder()
		a.uiPhotoAway(w, httptest.NewRequest("POST", "/ui/photoaway", strings.NewReader(`{"share":"0","path":"`+path+`"}`)))
		return w.Code
	}
	if away("notes.bin") != 404 || away("../x.jpg") == 200 {
		t.Fatal("only photos inside the share may be moved")
	}
	if away("a.jpg") != 200 {
		t.Fatal("photo not moved")
	}
	if _, err := os.Stat(filepath.Join(dir, ".syncdeck-removed", "a.jpg")); err != nil {
		t.Fatal(err)
	}
	if len(scanLibrary([]string{dir})) != 0 {
		t.Fatal("set-aside photo still listed")
	}
}
