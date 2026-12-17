package core

import (
	"errors"
	"fmt"
	"strings"
)

// A small QR code encoder (byte mode, error correction level M, versions 1 to 10).
// It lets the dashboard show a scannable code for guest links without any outside library.

type qrBlockInfo struct {
	dataTotal int // data codewords
	ecPer     int // error correction codewords per block
	blocks    int
}

var qrTable = [11]qrBlockInfo{{}, {16, 10, 1}, {28, 16, 1}, {44, 26, 1}, {64, 18, 2}, {86, 24, 2},
	{108, 16, 4}, {124, 18, 4}, {154, 22, 4}, {182, 22, 5}, {216, 26, 5}}

var qrAlign = [11][]int{nil, nil, {6, 18}, {6, 22}, {6, 26}, {6, 30}, {6, 34}, {6, 22, 38}, {6, 24, 42}, {6, 26, 46}, {6, 28, 50}}

func gfMul(x, y int) int {
	z := 0
	for i := 7; i >= 0; i-- {
		z = (z << 1) ^ ((z >> 7) * 0x11D)
		z ^= ((y >> uint(i)) & 1) * x
	}
	return z
}

func rsDivisor(degree int) []int {
	res := make([]int, degree)
	res[degree-1] = 1
	root := 1
	for i := 0; i < degree; i++ {
		for j := 0; j < len(res); j++ {
			res[j] = gfMul(res[j], root)
			if j+1 < len(res) {
				res[j] ^= res[j+1]
			}
		}
		root = gfMul(root, 2)
	}
	return res
}

func rsRemainder(data []int, div []int) []int {
	res := make([]int, len(div))
	for _, b := range data {
		f := b ^ res[0]
		copy(res, res[1:])
		res[len(res)-1] = 0
		for i := range res {
			res[i] ^= gfMul(div[i], f)
		}
	}
	return res
}

type qrGrid struct {
	n  int
	m  [][]bool
	fn [][]bool
}

func (g *qrGrid) set(x, y int, v bool) {
	if x >= 0 && y >= 0 && x < g.n && y < g.n {
		g.m[y][x] = v
		g.fn[y][x] = true
	}
}

func bitAt(v, i int) bool { return (v>>uint(i))&1 == 1 }

func (g *qrGrid) formatBits(mask int) {
	data := 0<<3 | mask // level M = 00
	rem := data
	for i := 0; i < 10; i++ {
		rem = (rem << 1) ^ ((rem >> 9) * 0x537)
	}
	bits := (data<<10 | rem) ^ 0x5412
	for i := 0; i <= 5; i++ {
		g.set(8, i, bitAt(bits, i))
	}
	g.set(8, 7, bitAt(bits, 6))
	g.set(8, 8, bitAt(bits, 7))
	g.set(7, 8, bitAt(bits, 8))
	for i := 9; i < 15; i++ {
		g.set(14-i, 8, bitAt(bits, i))
	}
	for i := 0; i < 8; i++ {
		g.set(g.n-1-i, 8, bitAt(bits, i))
	}
	for i := 8; i < 15; i++ {
		g.set(8, g.n-15+i, bitAt(bits, i))
	}
	g.set(8, g.n-8, true)
}

func qrMaskCond(mask, x, y int) bool {
	switch mask {
	case 0:
		return (x+y)%2 == 0
	case 1:
		return y%2 == 0
	case 2:
		return x%3 == 0
	case 3:
		return (x+y)%3 == 0
	case 4:
		return (x/3+y/2)%2 == 0
	case 5:
		return x*y%2+x*y%3 == 0
	case 6:
		return (x*y%2+x*y%3)%2 == 0
	}
	return ((x+y)%2+x*y%3)%2 == 0
}

func qrPenalty(m [][]bool) int {
	n := len(m)
	p := 0
	for pass := 0; pass < 2; pass++ {
		for a := 0; a < n; a++ {
			run := 1
			for b := 1; b < n; b++ {
				cur, prev := m[a][b], m[a][b-1]
				if pass == 1 {
					cur, prev = m[b][a], m[b-1][a]
				}
				if cur == prev {
					run++
					if run == 5 {
						p += 3
					} else if run > 5 {
						p++
					}
				} else {
					run = 1
				}
			}
		}
	}
	for y := 0; y+1 < n; y++ {
		for x := 0; x+1 < n; x++ {
			if m[y][x] == m[y][x+1] && m[y][x] == m[y+1][x] && m[y][x] == m[y+1][x+1] {
				p += 3
			}
		}
	}
	return p
}

// QRMatrix returns the dark/light modules of a QR code holding text.
func QRMatrix(text string) ([][]bool, error) {
	data := []byte(text)
	ver := 0
	for v := 1; v <= 10; v++ {
		cc := 8
		if v >= 10 {
			cc = 16
		}
		if 4+cc+8*len(data) <= qrTable[v].dataTotal*8 {
			ver = v
			break
		}
	}
	if ver == 0 {
		return nil, errors.New("text too long for the code")
	}
	info := qrTable[ver]
	var bits []bool
	put := func(v, n int) {
		for i := n - 1; i >= 0; i-- {
			bits = append(bits, bitAt(v, i))
		}
	}
	put(4, 4)
	if ver >= 10 {
		put(len(data), 16)
	} else {
		put(len(data), 8)
	}
	for _, b := range data {
		put(int(b), 8)
	}
	capBits := info.dataTotal * 8
	for i := 0; i < 4 && len(bits) < capBits; i++ {
		bits = append(bits, false)
	}
	for len(bits)%8 != 0 {
		bits = append(bits, false)
	}
	cw := make([]int, 0, info.dataTotal)
	for i := 0; i < len(bits); i += 8 {
		v := 0
		for j := 0; j < 8; j++ {
			v <<= 1
			if bits[i+j] {
				v |= 1
			}
		}
		cw = append(cw, v)
	}
	for pad := 0xEC; len(cw) < info.dataTotal; pad ^= 0xEC ^ 0x11 {
		cw = append(cw, pad)
	}
	// split into blocks (short blocks first), add error correction, interleave
	short := info.dataTotal / info.blocks
	longCount := info.dataTotal % info.blocks
	div := rsDivisor(info.ecPer)
	var dblocks, eblocks [][]int
	pos := 0
	for i := 0; i < info.blocks; i++ {
		l := short
		if i >= info.blocks-longCount {
			l++
		}
		d := cw[pos : pos+l]
		pos += l
		dblocks = append(dblocks, d)
		eblocks = append(eblocks, rsRemainder(d, div))
	}
	var final []int
	for i := 0; i <= short; i++ {
		for _, d := range dblocks {
			if i < len(d) {
				final = append(final, d[i])
			}
		}
	}
	for i := 0; i < info.ecPer; i++ {
		for _, e := range eblocks {
			final = append(final, e[i])
		}
	}
	n := ver*4 + 17
	g := &qrGrid{n: n}
	g.m = make([][]bool, n)
	g.fn = make([][]bool, n)
	for i := range g.m {
		g.m[i] = make([]bool, n)
		g.fn[i] = make([]bool, n)
	}
	for i := 0; i < n; i++ {
		g.set(6, i, i%2 == 0)
		g.set(i, 6, i%2 == 0)
	}
	for _, c := range [][2]int{{3, 3}, {n - 4, 3}, {3, n - 4}} {
		for dy := -4; dy <= 4; dy++ {
			for dx := -4; dx <= 4; dx++ {
				d := dx
				if d < 0 {
					d = -d
				}
				ady := dy
				if ady < 0 {
					ady = -ady
				}
				if ady > d {
					d = ady
				}
				g.set(c[0]+dx, c[1]+dy, d != 2 && d != 4)
			}
		}
	}
	pos2 := qrAlign[ver]
	for i, a := range pos2 {
		for j, b := range pos2 {
			if (i == 0 && j == 0) || (i == 0 && j == len(pos2)-1) || (i == len(pos2)-1 && j == 0) {
				continue
			}
			for dy := -2; dy <= 2; dy++ {
				for dx := -2; dx <= 2; dx++ {
					d := dx
					if d < 0 {
						d = -d
					}
					ady := dy
					if ady < 0 {
						ady = -ady
					}
					if ady > d {
						d = ady
					}
					g.set(a+dx, b+dy, d != 1)
				}
			}
		}
	}
	g.formatBits(0)
	if ver >= 7 {
		rem := ver
		for i := 0; i < 12; i++ {
			rem = (rem << 1) ^ ((rem >> 11) * 0x1F25)
		}
		bits := ver<<12 | rem
		for i := 0; i < 18; i++ {
			a, b := n-11+i%3, i/3
			g.set(a, b, bitAt(bits, i))
			g.set(b, a, bitAt(bits, i))
		}
	}
	// place data bits in the zigzag order
	idx := 0
	for right := n - 1; right >= 1; right -= 2 {
		if right == 6 {
			right = 5
		}
		for vert := 0; vert < n; vert++ {
			for j := 0; j < 2; j++ {
				x := right - j
				y := vert
				if (right+1)&2 == 0 {
					y = n - 1 - vert
				}
				if !g.fn[y][x] && idx < len(final)*8 {
					g.m[y][x] = bitAt(final[idx>>3], 7-(idx&7))
					idx++
				}
			}
		}
	}
	// choose the mask with the lowest penalty
	best, bestP := 0, -1
	apply := func(mask int) {
		for y := 0; y < n; y++ {
			for x := 0; x < n; x++ {
				if !g.fn[y][x] && qrMaskCond(mask, x, y) {
					g.m[y][x] = !g.m[y][x]
				}
			}
		}
	}
	for mask := 0; mask < 8; mask++ {
		apply(mask)
		p := qrPenalty(g.m)
		apply(mask) // undo
		if bestP < 0 || p < bestP {
			best, bestP = mask, p
		}
	}
	apply(best)
	g.formatBits(best)
	return g.m, nil
}

// QRSVG draws the code as an SVG picture with the quiet border scanners need.
func QRSVG(text string) (string, error) {
	m, err := QRMatrix(text)
	if err != nil {
		return "", err
	}
	n := len(m)
	var sb strings.Builder
	fmt.Fprintf(&sb, `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 %d %d" shape-rendering="crispEdges"><rect width="100%%" height="100%%" fill="#fff"/>`, n+8, n+8)
	for y := 0; y < n; y++ {
		for x := 0; x < n; x++ {
			if m[y][x] {
				fmt.Fprintf(&sb, `<rect x="%d" y="%d" width="1" height="1" fill="#000"/>`, x+4, y+4)
			}
		}
	}
	sb.WriteString("</svg>")
	return sb.String(), nil
}
