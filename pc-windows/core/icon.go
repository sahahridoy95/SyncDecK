package core

import (
	"bytes"
	"encoding/binary"
	"image"
	"image/color"
	"image/png"
	"math"
)

// IconICO returns the SyncDecK tray icon as an .ico (PNG inside), drawn in code so
// no binary asset has to live in the repository. Canonical artwork: brand/logo.svg.
func IconICO() []byte {
	const size = 64
	var pngBuf bytes.Buffer
	_ = png.Encode(&pngBuf, renderIcon(size))
	var out bytes.Buffer
	binary.Write(&out, binary.LittleEndian, [3]uint16{0, 1, 1})
	out.Write([]byte{size, size, 0, 0})
	binary.Write(&out, binary.LittleEndian, [2]uint16{1, 32})
	binary.Write(&out, binary.LittleEndian, uint32(pngBuf.Len()))
	binary.Write(&out, binary.LittleEndian, uint32(22))
	out.Write(pngBuf.Bytes())
	return out.Bytes()
}

func inRound(x, y, x0, y0, w, h, r float64) bool {
	if x < x0 || y < y0 || x > x0+w || y > y0+h {
		return false
	}
	cx := math.Min(math.Max(x, x0+r), x0+w-r)
	cy := math.Min(math.Max(y, y0+r), y0+h-r)
	return math.Hypot(x-cx, y-cy) <= r
}

func inTri(px, py float64, t [6]float64) bool {
	d := func(ax, ay, bx, by float64) float64 { return (px-bx)*(ay-by) - (ax-bx)*(py-by) }
	d1 := d(t[0], t[1], t[2], t[3])
	d2 := d(t[2], t[3], t[4], t[5])
	d3 := d(t[4], t[5], t[0], t[1])
	return !((d1 < 0 || d2 < 0 || d3 < 0) && (d1 > 0 || d2 > 0 || d3 > 0))
}

func lerp(a, b color.NRGBA, t float64) color.NRGBA {
	t = math.Min(math.Max(t, 0), 1)
	f := func(x, y uint8) uint8 { return uint8(float64(x) + (float64(y)-float64(x))*t) }
	return color.NRGBA{f(a.R, b.R), f(a.G, b.G), f(a.B, b.B), 255}
}

func sample(x, y float64) (color.NRGBA, bool) {
	if !inRound(x, y, 0, 0, 100, 100, 22) {
		return color.NRGBA{}, false
	}
	blue, cyan := color.NRGBA{0x3B, 0x82, 0xF6, 255}, color.NRGBA{0x22, 0xD3, 0xEE, 255}
	lime, green := color.NRGBA{0xA3, 0xE6, 0x35, 255}, color.NRGBA{0x22, 0xC5, 0x5E, 255}
	c := color.NRGBA{0x0B, 0x0D, 0x11, 255}
	if inRound(x, y, 14, 14, 72, 72, 18) {
		c = color.NRGBA{0x12, 0x14, 0x1A, 255}
		if !inRound(x, y, 17, 17, 66, 66, 15) {
			c = color.NRGBA{0x2A, 0x2F, 0x3A, 255}
		}
	}
	ang := func(cx, cy float64) float64 {
		a := math.Atan2(y-cy, x-cx) * 180 / math.Pi
		if a < 0 {
			a += 360
		}
		return a
	}
	if math.Abs(math.Hypot(x-50, y-35)-16) <= 3.5 {
		if a := ang(50, 35); a >= 90 && a <= 340 {
			return lerp(blue, cyan, (x-34)/32), true
		}
	}
	if math.Abs(math.Hypot(x-50, y-65)-16) <= 3.5 {
		if a := ang(50, 65); a >= 270 || a <= 160 {
			return lerp(lime, green, (x-34)/32), true
		}
	}
	if inTri(x, y, [6]float64{69.7, 27.8, 67.4, 36.1, 60.3, 31.2}) {
		return cyan, true
	}
	if inTri(x, y, [6]float64{30.3, 72.2, 32.6, 63.9, 39.7, 68.8}) {
		return green, true
	}
	return c, true
}

func renderIcon(size int) *image.NRGBA {
	img := image.NewNRGBA(image.Rect(0, 0, size, size))
	const ss = 4
	for py := 0; py < size; py++ {
		for px := 0; px < size; px++ {
			var r, g, b, a float64
			for sy := 0; sy < ss; sy++ {
				for sx := 0; sx < ss; sx++ {
					x := (float64(px) + (float64(sx)+0.5)/ss) * 100 / float64(size)
					y := (float64(py) + (float64(sy)+0.5)/ss) * 100 / float64(size)
					if c, ok := sample(x, y); ok {
						r += float64(c.R)
						g += float64(c.G)
						b += float64(c.B)
						a++
					}
				}
			}
			if a > 0 {
				img.SetNRGBA(px, py, color.NRGBA{uint8(r / a), uint8(g / a), uint8(b / a), uint8(a / (ss * ss) * 255)})
			}
		}
	}
	return img
}
