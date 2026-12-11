package core

import (
	"bytes"
	"context"
	"fmt"
	"io"
	"net/http/httptest"
	"testing"
	"time"
)

// The stream must start with SPS and PPS (so a phone can start decoding) and carry an IDR frame.
func TestGameVideoStream(t *testing.T) {
	if ffmpegPath() == "" {
		t.Skip("ffmpeg not installed here")
	}
	gameSource = func(w, h, fps int) []string {
		return []string{"-f", "lavfi", "-i", fmt.Sprintf("testsrc2=size=%dx%d:rate=%d,format=yuv420p", w, h, fps)}
	}
	defer func() { gameSource = nil }()

	ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	defer cancel()
	srv := httptest.NewServer(nil)
	srv.Close()
	rec := httptest.NewRecorder()
	req := httptest.NewRequest("GET", "/api/game/video?w=640&h=360&fps=30&q=fast", nil).WithContext(ctx)
	done := make(chan struct{})
	go func() { (&App{}).apiGameVideo(rec, req); close(done) }()
	time.Sleep(3 * time.Second)
	cancel()
	<-done
	body, _ := io.ReadAll(rec.Body)
	if len(body) < 2000 {
		t.Fatalf("stream too short: %d bytes", len(body))
	}
	if !bytes.HasPrefix(body, []byte{0, 0, 0, 1}) {
		t.Fatalf("not Annex B")
	}
	types := map[byte]bool{}
	for i := 0; i+4 < len(body); i++ {
		if body[i] == 0 && body[i+1] == 0 && body[i+2] == 1 {
			types[body[i+3]&0x1f] = true
		}
	}
	for _, want := range []byte{7, 8, 5} {
		if !types[want] {
			t.Fatalf("missing NAL type %d, have %v", want, types)
		}
	}
	if rec.Header().Get("X-Size") != "640x360" {
		t.Fatalf("size header %q", rec.Header().Get("X-Size"))
	}
	t.Logf("encoder=%s bytes=%d", rec.Header().Get("X-Encoder"), len(body))
}
