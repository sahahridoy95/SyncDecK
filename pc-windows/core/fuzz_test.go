package core

import "testing"

func FuzzQRMatrix(f *testing.F) {
	f.Add("http://192.168.0.5:45455/s/abc")
	f.Add("")
	f.Add("বাংলা")
	f.Fuzz(func(t *testing.T, s string) {
		m, err := QRMatrix(s)
		if err == nil && len(m) == 0 {
			t.Fatal("empty matrix without error")
		}
	})
}

func FuzzSafeURL(f *testing.F) {
	f.Add("https://a.b")
	f.Add("%%%")
	f.Fuzz(func(t *testing.T, s string) { _ = safeURL(s) })
}

func FuzzHostOf(f *testing.F) {
	f.Add("1.2.3.4:5")
	f.Add("[::1]:80")
	f.Fuzz(func(t *testing.T, s string) { _ = hostOf(s) })
}
