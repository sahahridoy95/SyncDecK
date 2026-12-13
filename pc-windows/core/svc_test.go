package core

import (
	"bufio"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func svcApp(t *testing.T) (*App, string) {
	dir := t.TempDir()
	share := filepath.Join(dir, "Media")
	os.MkdirAll(filepath.Join(share, "sub"), 0o755)
	os.WriteFile(filepath.Join(share, "a.txt"), []byte("hello"), 0o644)
	os.WriteFile(filepath.Join(share, "movie.mp4"), []byte("0123456789"), 0o644)
	os.WriteFile(filepath.Join(share, "sub", "b.mp3"), []byte("abc"), 0o644)
	cfg, err := LoadConfigFrom(filepath.Join(dir, "c.json"))
	if err != nil {
		t.Fatal(err)
	}
	if err := cfg.AddShare(share); err != nil {
		t.Fatal(err)
	}
	return New(cfg, 0, 0), share
}

func TestVFSStaysInside(t *testing.T) {
	a, share := svcApp(t)
	v := vfs{a.Cfg}
	for _, bad := range []string{"/Media/../../etc/passwd", "/Media/..\\..\\x", "/Nope/a"} {
		real, _, err := v.resolve(bad)
		if err == nil && !strings.HasPrefix(real, share) {
			t.Fatalf("%s escaped to %s", bad, real)
		}
	}
	if !v.isShareRoot("/Media") || v.isShareRoot("/Media/sub") {
		t.Fatal("share root detection")
	}
}

type ftpc struct {
	c  net.Conn
	rd *bufio.Reader
}

func (f *ftpc) cmd(t *testing.T, s string) string {
	fmt.Fprintf(f.c, "%s\r\n", s)
	return f.line(t)
}
func (f *ftpc) line(t *testing.T) string {
	l, err := f.rd.ReadString('\n')
	if err != nil {
		t.Fatal(err)
	}
	return strings.TrimSpace(l)
}

func pasvConn(t *testing.T, f *ftpc) net.Conn {
	r := f.cmd(t, "PASV")
	i, j := strings.Index(r, "("), strings.Index(r, ")")
	var a, b, c, d, p1, p2 int
	fmt.Sscanf(r[i+1:j], "%d,%d,%d,%d,%d,%d", &a, &b, &c, &d, &p1, &p2)
	dc, err := net.Dial("tcp", fmt.Sprintf("127.0.0.1:%d", p1*256+p2))
	if err != nil {
		t.Fatal(err)
	}
	return dc
}

func TestFTP(t *testing.T) {
	a, share := svcApp(t)
	if err := a.services().Set("ftp", true); err != nil {
		t.Skip("no ftp port: ", err)
	}
	defer a.services().StopAll()
	c, err := net.Dial("tcp", fmt.Sprintf("127.0.0.1:%d", a.services().fptP))
	if err != nil {
		t.Fatal(err)
	}
	f := &ftpc{c, bufio.NewReader(c)}
	f.line(t)
	f.cmd(t, "USER syncdeck")
	if r := f.cmd(t, "PASS wrong"); !strings.HasPrefix(r, "530") {
		t.Fatal("wrong password accepted: " + r)
	}
	f.cmd(t, "USER syncdeck")
	if r := f.cmd(t, "PASS "+a.svcPass()); !strings.HasPrefix(r, "230") {
		t.Fatal(r)
	}
	// list top
	dc := pasvConn(t, f)
	f.cmd(t, "LIST")
	b, _ := io.ReadAll(dc)
	f.line(t)
	if !strings.Contains(string(b), "Media") {
		t.Fatalf("top list: %s", b)
	}
	// download
	dc = pasvConn(t, f)
	f.cmd(t, "RETR /Media/a.txt")
	b, _ = io.ReadAll(dc)
	f.line(t)
	if string(b) != "hello" {
		t.Fatalf("retr: %q", b)
	}
	// read-only by default
	if r := f.cmd(t, "MKD /Media/new"); !strings.HasPrefix(r, "550") {
		t.Fatal("write allowed while read-only: " + r)
	}
	// allow writing, then upload
	a.Cfg.Update(func(c *Config) { c.SvcWrite = true })
	dc = pasvConn(t, f)
	f.cmd(t, "STOR /Media/up.txt")
	dc.Write([]byte("uploaded"))
	dc.Close()
	f.line(t)
	if got, _ := os.ReadFile(filepath.Join(share, "up.txt")); string(got) != "uploaded" {
		t.Fatalf("stor: %q", got)
	}
	// cannot touch the top or escape
	if r := f.cmd(t, "DELE /Media"); !strings.HasPrefix(r, "550") {
		t.Fatal("share root deleted: " + r)
	}
	if r := f.cmd(t, "RETR /Media/../../x"); !strings.HasPrefix(r, "550") {
		t.Fatal("escape: " + r)
	}
}

func TestDAV(t *testing.T) {
	a, share := svcApp(t)
	d := &davServer{v: vfs{a.Cfg}, user: "u", pass: "p", write: func() bool { return true }}
	srv := httptest.NewServer(http.HandlerFunc(d.serve))
	defer srv.Close()
	do := func(method, p, body string, hdr map[string]string) (*http.Response, string) {
		req, _ := http.NewRequest(method, srv.URL+p, strings.NewReader(body))
		req.SetBasicAuth("u", "p")
		for k, v := range hdr {
			req.Header.Set(k, v)
		}
		r, err := http.DefaultClient.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		b, _ := io.ReadAll(r.Body)
		r.Body.Close()
		return r, string(b)
	}
	req, _ := http.NewRequest("PROPFIND", srv.URL+"/", nil)
	if r, _ := http.DefaultClient.Do(req); r.StatusCode != 401 {
		t.Fatal("no auth needed")
	}
	r, b := do("PROPFIND", "/", "", map[string]string{"Depth": "1"})
	if r.StatusCode != 207 || !strings.Contains(b, "Media") {
		t.Fatalf("propfind %d %s", r.StatusCode, b)
	}
	r, b = do("GET", "/Media/a.txt", "", nil)
	if r.StatusCode != 200 || b != "hello" {
		t.Fatal("get", r.StatusCode, b)
	}
	if r, _ = do("PUT", "/Media/new.txt", "xyz", nil); r.StatusCode != 201 {
		t.Fatal("put", r.StatusCode)
	}
	if got, _ := os.ReadFile(filepath.Join(share, "new.txt")); string(got) != "xyz" {
		t.Fatal("put content")
	}
	if r, _ = do("MOVE", "/Media/new.txt", "", map[string]string{"Destination": srv.URL + "/Media/moved.txt"}); r.StatusCode != 201 {
		t.Fatal("move", r.StatusCode)
	}
	if r, _ = do("DELETE", "/Media/moved.txt", "", nil); r.StatusCode != 204 {
		t.Fatal("delete", r.StatusCode)
	}
	if r, _ = do("DELETE", "/Media", "", nil); r.StatusCode != 403 {
		t.Fatal("share root must be protected", r.StatusCode)
	}
	if r, _ = do("PUT", "/Media/../../evil", "x", nil); r.StatusCode == 201 {
		if _, err := os.Stat(filepath.Join(filepath.Dir(share), "evil")); err == nil {
			t.Fatal("escaped the share")
		}
	}
}

func TestDLNABrowse(t *testing.T) {
	a, _ := svcApp(t)
	d := &dlnaServer{v: vfs{a.Cfg}, name: "PC", uuid: "uuid:x", port: 1}
	mux := http.NewServeMux()
	mux.HandleFunc("/cds/control", d.cdsControl)
	mux.HandleFunc("/m/", d.media)
	srv := httptest.NewServer(mux)
	defer srv.Close()
	browse := func(id string) string {
		body := `<s:Envelope><s:Body><u:Browse><ObjectID>` + id + `</ObjectID><BrowseFlag>BrowseDirectChildren</BrowseFlag><Filter>*</Filter><StartingIndex>0</StartingIndex><RequestedCount>0</RequestedCount></u:Browse></s:Body></s:Envelope>`
		req, _ := http.NewRequest("POST", srv.URL+"/cds/control", strings.NewReader(body))
		req.Header.Set("SOAPAction", `"urn:schemas-upnp-org:service:ContentDirectory:1#Browse"`)
		r, err := http.DefaultClient.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		b, _ := io.ReadAll(r.Body)
		return string(b)
	}
	top := browse("0")
	if !strings.Contains(top, "Media") {
		t.Fatalf("top: %s", top)
	}
	inner := browse(idOf("/Media"))
	if !strings.Contains(inner, "movie.mp4") || strings.Contains(inner, "a.txt") {
		t.Fatalf("only media should show: %s", inner)
	}
	r, _ := http.Get(srv.URL + "/m/Media/movie.mp4")
	b, _ := io.ReadAll(r.Body)
	if string(b) != "0123456789" {
		t.Fatal("media body")
	}
	if r, _ = http.Get(srv.URL + "/m/Media/a.txt"); r.StatusCode != 404 {
		t.Fatal("non-media must not be offered")
	}
}

func TestLinksAndDrop(t *testing.T) {
	a, share := svcApp(t)
	mux := http.NewServeMux()
	mux.HandleFunc("/s/", a.linkGet)
	mux.HandleFunc("/drop/", a.linkDrop)
	srv := httptest.NewServer(mux)
	defer srv.Close()
	tok := a.newLink("get", filepath.Join(share, "a.txt"), 5, 1)
	r, _ := http.Get(srv.URL + "/s/" + tok)
	b, _ := io.ReadAll(r.Body)
	if string(b) != "hello" {
		t.Fatal("link body", string(b))
	}
	if r, _ = http.Get(srv.URL + "/s/" + tok); r.StatusCode != 410 {
		t.Fatal("link must be used up", r.StatusCode)
	}
	if r, _ = http.Get(srv.URL + "/drop/nope"); r.StatusCode != 410 {
		t.Fatal("bad drop token")
	}
	dt := a.newLink("drop", "", 5, 100)
	if r, _ = http.Get(srv.URL + "/drop/" + dt); r.StatusCode != 200 {
		t.Fatal("drop page")
	}
}
