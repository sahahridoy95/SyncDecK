package core

import (
	"net/http"
	"testing"
)

func TestDashboardRefusesForeignHost(t *testing.T) {
	_, srv, _ := mk(t, "H")
	req, _ := http.NewRequest("GET", srv.URL+"/", nil)
	req.Host = "evil.example:45455"
	r, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	r.Body.Close()
	if r.StatusCode != 404 {
		t.Fatalf("foreign host want 404 got %d", r.StatusCode)
	}
	if !localHost("127.0.0.1:45455") || !localHost("localhost:1") || localHost("evil.example") {
		t.Fatal("host check wrong")
	}
}
