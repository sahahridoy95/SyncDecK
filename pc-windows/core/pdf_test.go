package core

import (
	"bytes"
	"image"
	"image/png"
	"os"
	"testing"
)

func TestPhotosPDF(t *testing.T) {
	p := t.TempDir() + "/a.png"
	f, _ := os.Create(p)
	_ = png.Encode(f, image.NewRGBA(image.Rect(0, 0, 40, 20)))
	f.Close()
	d, err := photosPDF([]string{p, p})
	if err != nil || !bytes.HasPrefix(d, []byte("%PDF-1.4")) || !bytes.Contains(d, []byte("/Count 2")) || !bytes.HasSuffix(d, []byte("%%EOF\n")) {
		t.Fatal("bad pdf", err)
	}
	if os.Getenv("PDFOUT") != "" {
		_ = os.WriteFile(os.Getenv("PDFOUT"), d, 0o600)
	}
}
