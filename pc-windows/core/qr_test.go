package core

import (
	"image"
	"image/color"
	"image/png"
	"os"
	"testing"
)

// TestQRWritesPNGs renders sample codes to a folder when QR_OUT is set, so an outside decoder can check them.
func TestQRWritesPNGs(t *testing.T) {
	out := os.Getenv("QR_OUT")
	if out == "" {
		t.Skip("QR_OUT not set")
	}
	texts := map[string]string{
		"v1":  "HELLO",
		"v3":  "http://192.168.1.20:45455/drop/0123456789abcdef01234567",
		"v6":  "http://192.168.100.100:45455/drop/0123456789abcdef01234567?name=guest&x=1234567890123456789012345678901234567890",
		"v10": string(make([]byte, 0)) + "http://192.168.1.20:45455/drop/0123456789abcdef01234567/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
	}
	for name, txt := range texts {
		m, err := QRMatrix(txt)
		if err != nil {
			t.Fatal(name, err)
		}
		s := 8
		n := len(m) + 8
		img := image.NewGray(image.Rect(0, 0, n*s, n*s))
		for i := range img.Pix {
			img.Pix[i] = 255
		}
		for y := range m {
			for x := range m {
				if m[y][x] {
					for dy := 0; dy < s; dy++ {
						for dx := 0; dx < s; dx++ {
							img.SetGray((x+4)*s+dx, (y+4)*s+dy, color.Gray{0})
						}
					}
				}
			}
		}
		f, _ := os.Create(out + "/" + name + ".png")
		_ = png.Encode(f, img)
		f.Close()
		os.WriteFile(out+"/"+name+".txt", []byte(txt), 0o600)
	}
}

func TestQRTooLong(t *testing.T) {
	if _, err := QRMatrix(string(make([]byte, 400))); err == nil {
		t.Fatal("expected error")
	}
}
