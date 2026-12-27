package core

import "testing"

func TestCanvas(t *testing.T) {
	var b canvasBox
	good := &Stroke{Color: "#ff0000", Width: 4, P: []float64{0, 0, 1, 1}}
	if !b.apply("add", good) || b.apply("add", &Stroke{Color: "red;x", Width: 4, P: []float64{0, 0}}) ||
		b.apply("add", &Stroke{Color: "#ff0000", Width: 4, P: []float64{0, 2}}) || b.apply("add", nil) {
		t.Fatal("validation")
	}
	if !b.apply("undo", nil) || len(b.strokes) != 0 || b.version != 2 {
		t.Fatal("undo", b.version)
	}
}
