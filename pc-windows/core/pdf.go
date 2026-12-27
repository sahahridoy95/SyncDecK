package core

import (
	"bytes"
	"errors"
	"fmt"
	"image"
	"image/draw"
	_ "image/gif" // photo formats that can go into a PDF
	"image/jpeg"
	_ "image/png"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"time"
)

// photosPDF puts each picture on its own page, sized to fit A4.
func photosPDF(files []string) ([]byte, error) {
	var b bytes.Buffer
	var at []int
	obj := func(body string, stream []byte) {
		at = append(at, b.Len())
		fmt.Fprintf(&b, "%d 0 obj\n%s\n", len(at), body)
		if stream != nil {
			b.WriteString("stream\n")
			b.Write(stream)
			b.WriteString("\nendstream\n")
		}
		b.WriteString("endobj\n")
	}
	b.WriteString("%PDF-1.4\n")
	n := len(files)
	kids := make([]string, n)
	for i := range kids {
		kids[i] = fmt.Sprintf("%d 0 R", 3+i*3)
	}
	obj("<</Type/Catalog/Pages 2 0 R>>", nil)
	obj(fmt.Sprintf("<</Type/Pages/Count %d/Kids[%s]>>", n, strings.Join(kids, " ")), nil)
	for i, f := range files {
		r, err := os.Open(f)
		if err != nil {
			return nil, err
		}
		cfg, _, err := image.DecodeConfig(r)
		if err != nil || cfg.Width < 1 || cfg.Height < 1 || cfg.Width > 12000 || cfg.Height > 12000 || cfg.Width*cfg.Height > 60_000_000 {
			r.Close()
			return nil, errors.New("cannot use " + filepath.Base(f))
		}
		_, _ = r.Seek(0, 0)
		img, _, err := image.Decode(r)
		r.Close()
		if err != nil {
			return nil, errors.New("cannot read " + filepath.Base(f))
		}
		rgba := image.NewRGBA(image.Rect(0, 0, cfg.Width, cfg.Height))
		draw.Draw(rgba, rgba.Bounds(), image.White, image.Point{}, draw.Src)
		draw.Draw(rgba, rgba.Bounds(), img, img.Bounds().Min, draw.Over)
		var j bytes.Buffer
		if err := jpeg.Encode(&j, rgba, &jpeg.Options{Quality: 82}); err != nil {
			return nil, err
		}
		w, h := float64(cfg.Width), float64(cfg.Height)
		s := min(595/w, 842/h)
		w, h = w*s, h*s
		draw := fmt.Sprintf("q %.2f 0 0 %.2f %.2f %.2f cm /I Do Q", w, h, (595-w)/2, (842-h)/2)
		p := 3 + i*3
		obj(fmt.Sprintf("<</Type/Page/Parent 2 0 R/MediaBox[0 0 595 842]/Resources<</XObject<</I %d 0 R>>>>/Contents %d 0 R>>", p+2, p+1), nil)
		obj(fmt.Sprintf("<</Length %d>>", len(draw)), []byte(draw))
		obj(fmt.Sprintf("<</Type/XObject/Subtype/Image/Width %d/Height %d/ColorSpace/DeviceRGB/BitsPerComponent 8/Filter/DCTDecode/Length %d>>", cfg.Width, cfg.Height, j.Len()), j.Bytes())
	}
	x := b.Len()
	fmt.Fprintf(&b, "xref\n0 %d\n0000000000 65535 f \n", len(at)+1)
	for _, o := range at {
		fmt.Fprintf(&b, "%010d 00000 n \n", o)
	}
	fmt.Fprintf(&b, "trailer\n<</Size %d/Root 1 0 R>>\nstartxref\n%d\n%%%%EOF\n", len(at)+1, x)
	return b.Bytes(), nil
}

// uiToPDF turns picked shared photos into one PDF beside the first of them.
func (a *App) uiToPDF(w http.ResponseWriter, r *http.Request) {
	var q struct {
		Items []struct{ Share, Path string }
	}
	if r.Method != http.MethodPost || readJSON(r, &q) != nil || len(q.Items) == 0 || len(q.Items) > 40 {
		writeJSON(w, 400, map[string]any{"ok": false, "error": "pick 1 to 40 photos"})
		return
	}
	var files []string
	for _, it := range q.Items {
		full, err := a.Cfg.resolve(it.Share, it.Path)
		if err != nil || mediaKinds[strings.ToLower(filepath.Ext(full))] != "photo" {
			writeJSON(w, 404, map[string]any{"ok": false, "error": "photo not found"})
			return
		}
		files = append(files, full)
	}
	data, err := photosPDF(files)
	name := "SyncDecK-" + time.Now().Format("20060102-150405.000") + ".pdf"
	if err == nil {
		err = os.WriteFile(filepath.Join(filepath.Dir(files[0]), name), data, 0o600)
	}
	if err != nil {
		writeJSON(w, 500, map[string]any{"ok": false, "error": err.Error()})
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true, "name": name})
}
