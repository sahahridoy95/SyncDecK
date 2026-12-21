package core

import (
	"net/http"
	"strings"
	"testing"
)

func TestPairGuardLimitsAndLocks(t *testing.T) {
	g := newPairGuard()
	for i := 0; i < pairReqPerMin; i++ {
		if !g.Allow("1.1.1.1") {
			t.Fatalf("request %d should pass", i)
		}
	}
	if g.Allow("1.1.1.1") {
		t.Fatal("too many requests must be refused")
	}
	if !g.Allow("2.2.2.2") {
		t.Fatal("another address must not be affected")
	}
	locked := false
	for i := 0; i < pairMaxFails; i++ {
		locked = g.Fail("3.3.3.3")
	}
	if !locked || !g.Blocked("3.3.3.3") || g.Allow("3.3.3.3") {
		t.Fatal("wrong codes must lock the address")
	}
}

func TestAccessLevels(t *testing.T) {
	app, srv, _ := mk(t, "L")
	_ = app.Cfg.AddPeer(Peer{ID: "p9", Name: "ph", Type: "phone", Token: "tok9"})
	call := func(method, path, body string, query bool) int {
		u := srv.URL + path
		var req *http.Request
		if query {
			u += "?pid=p9&tok=tok9"
		}
		req, _ = http.NewRequest(method, u, strings.NewReader(body))
		if !query {
			req.Header.Set("X-Peer-Id", "p9")
			req.Header.Set("X-Token", "tok9")
		}
		r, err := http.DefaultClient.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		r.Body.Close()
		return r.StatusCode
	}
	if c := call("POST", "/api/ctl", `{"a":"state"}`, false); c != 200 {
		t.Fatalf("full access ctl got %d", c)
	}
	if !app.Cfg.SetPeerLevel("p9", LevelFiles) {
		t.Fatal("set level")
	}
	if c := call("POST", "/api/ctl", `{"a":"state"}`, false); c != 403 {
		t.Fatalf("files-only ctl want 403 got %d", c)
	}
	if c := call("GET", "/api/shares", "", false); c != 200 {
		t.Fatalf("files-only shares got %d", c)
	}
	app.Cfg.SetPeerLevel("p9", LevelView)
	if c := call("POST", "/api/upload", "", false); c != 403 {
		t.Fatalf("view upload want 403 got %d", c)
	}
	if c := call("GET", "/api/shares", "", true); c != 200 {
		t.Fatalf("query token GET got %d", c)
	}
	app.Cfg.SetPeerLevel("p9", LevelAll)
	if c := call("POST", "/api/ctl?x=1", `{"a":"state"}`, true); c != 401 {
		t.Fatalf("query token on POST must be refused, got %d", c)
	}
	if len(app.Sec.List()) == 0 {
		t.Fatal("denied access should be logged")
	}
	if app.Cfg.SetPeerLevel("p9", "root") || app.Cfg.SetPeerLevel("nobody", LevelAll) {
		t.Fatal("bad level or unknown device must be refused")
	}
}

func TestLoginGuardLocksGuessers(t *testing.T) {
	ip := "9.9.9.9"
	for i := 0; i < pairMaxFails; i++ {
		loginGuard.Fail(ip)
	}
	if !loginGuard.Blocked(ip) {
		t.Fatal("repeated wrong passwords must lock the address")
	}
	if loginGuard.Blocked("8.8.8.8") {
		t.Fatal("other addresses must stay free")
	}
}
