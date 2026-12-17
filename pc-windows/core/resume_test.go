package core

import (
	"bytes"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"testing"
	"time"
)

// A download that is cut in the middle must continue from the same byte and end up identical.
func TestDownloadResumesAfterDrop(t *testing.T) {
	home := t.TempDir()
	t.Setenv("HOME", home)
	t.Setenv("USERPROFILE", home)
	payload := bytes.Repeat([]byte("0123456789abcdef"), 40000) // 640 KB
	cut := false
	var sawRange string
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if rg := r.Header.Get("Range"); rg != "" {
			sawRange = rg
			http.ServeContent(w, r, "big.bin", time.Time{}, bytes.NewReader(payload))
			return
		}
		w.Header().Set("Content-Length", strconv.Itoa(len(payload)))
		w.WriteHeader(200)
		_, _ = w.Write(payload[:200000])
		w.(http.Flusher).Flush()
		cut = true
		panic(http.ErrAbortHandler) // drop the connection mid-file
	}))
	defer srv.Close()
	host, port, _ := net.SplitHostPort(strings.TrimPrefix(srv.URL, "http://"))
	pn, _ := strconv.Atoi(port)
	cfg, _ := LoadConfigFrom(filepath.Join(t.TempDir(), "c.json"))
	a := New(cfg, 0, 0)
	a.Download(Device{ID: "d1", Name: "Phone", IP: host, Port: pn}, "", "big.bin")
	deadline := time.Now().Add(15 * time.Second)
	for time.Now().Before(deadline) {
		l := a.Tr.List()
		if len(l) > 0 && l[0].Status != "active" {
			break
		}
		time.Sleep(100 * time.Millisecond)
	}
	l := a.Tr.List()
	if len(l) == 0 || l[0].Status != "done" {
		t.Fatalf("transfer did not finish: %+v", l)
	}
	got, err := os.ReadFile(filepath.Join(home, "Downloads", "SyncDecK", "big.bin"))
	if err != nil || !bytes.Equal(got, payload) {
		t.Fatalf("file differs (err=%v, len=%d)", err, len(got))
	}
	if !cut || !strings.HasPrefix(sawRange, "bytes=") {
		t.Fatalf("resume was not used (cut=%v range=%q)", cut, sawRange)
	}
}
