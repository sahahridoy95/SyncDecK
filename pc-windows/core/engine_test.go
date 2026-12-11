package core

import (
	"archive/zip"
	"os"
	"path/filepath"
	"testing"
)

func TestExtractExe(t *testing.T) {
	dir := t.TempDir()
	zp := filepath.Join(dir, "e.zip")
	f, _ := os.Create(zp)
	zw := zip.NewWriter(f)
	w, _ := zw.Create("ffmpeg-7.1-essentials/bin/ffmpeg.exe")
	w.Write([]byte("hello"))
	zw.Close()
	f.Close()
	dest := filepath.Join(dir, "out", "ffmpeg.exe")
	os.MkdirAll(filepath.Dir(dest), 0o755)
	if err := extractExe(zp, dest); err != nil {
		t.Fatal(err)
	}
	b, _ := os.ReadFile(dest)
	if string(b) != "hello" {
		t.Fatalf("got %q", b)
	}
	if err := extractExe(zp, filepath.Join(dir, "out", "other.exe")); err == nil {
		t.Fatal("expected not found")
	}
}
