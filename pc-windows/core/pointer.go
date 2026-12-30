package core

import (
	"image"
	"image/color"
)

// drawPointer paints a small arrow at x,y so the person watching can see the mouse.
func drawPointer(img *image.RGBA, x, y int) {
	for row := 0; row < 18; row++ {
		width := row*2/3 + 1
		for col := 0; col < width; col++ {
			c := color.RGBA{255, 255, 255, 255}
			if col == 0 || col == width-1 || row == 17 {
				c = color.RGBA{0, 0, 0, 255}
			}
			img.SetRGBA(x+col, y+row, c)
		}
	}
}
