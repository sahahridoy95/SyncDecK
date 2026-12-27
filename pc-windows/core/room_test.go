package core

import (
	"net/http/httptest"
	"strings"
	"testing"
)

func TestRoom(t *testing.T) {
	cfg, _ := LoadConfigFrom(t.TempDir() + "/c.json")
	a := New(cfg, 0, 0)
	h := a.Handler()
	call := func(method, url, ip, body string) int {
		r := httptest.NewRequest(method, url, strings.NewReader(body))
		r.RemoteAddr = ip + ":5000"
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		return w.Code
	}
	if call("GET", "/room?k=", "192.168.1.5", "") != 403 {
		t.Fatal("open without a room")
	}
	k := a.room.start()
	if call("GET", "/room?k="+k, "192.168.1.5", "") != 200 || call("GET", "/room?k=wrong", "192.168.1.5", "") != 403 || call("GET", "/room?k="+k, "8.8.8.8", "") != 403 {
		t.Fatal("guard")
	}
	if call("POST", "/room/do?k="+k, "192.168.1.5", `{"op":"add","stroke":{"p":[0,0,1,1],"c":"#000000","w":4}}`) != 200 ||
		call("POST", "/room/do?k="+k, "192.168.1.5", `{"op":"chat","text":" "}`) != 400 ||
		call("GET", "/room/media?k="+k, "192.168.1.5", "") != 404 {
		t.Fatal("ops")
	}
	if len(a.canvas.strokes) != 1 {
		t.Fatal("room must draw on the shared board")
	}
	a.Panic()
	if call("GET", "/room?k="+k, "192.168.1.5", "") != 403 {
		t.Fatal("panic must close the room")
	}
}
