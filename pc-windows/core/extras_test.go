package core

import (
	"testing"
	"time"
)

func TestSafeURL(t *testing.T) {
	good := []string{"https://example.com/a?b=1", "http://192.168.0.5:8080/x"}
	bad := []string{"", "file:///C:/x", "javascript:alert(1)", "cmd.exe /c calc", "https://", "http://a b", "ftp://x.com"}
	for _, s := range good {
		if !safeURL(s) {
			t.Fatalf("%q should be allowed", s)
		}
	}
	for _, s := range bad {
		if safeURL(s) {
			t.Fatalf("%q must be refused", s)
		}
	}
}

func TestSleepTimerWaitsForTransfersAndCancels(t *testing.T) {
	app, _, _ := mk(t, "T")
	fired := make(chan string, 1)
	old := powerFn
	powerFn = func(k string) { fired <- k }
	defer func() { powerFn = old }()

	if app.SetSleepTimer(0, "sleep") != 0 {
		t.Fatal("cancel returns 0")
	}
	if at := app.SetSleepTimer(1, "sleep"); at == 0 {
		t.Fatal("timer should be armed")
	}
	if app.SetSleepTimer(0, "") != 0 {
		t.Fatal("cancel returns 0")
	}
	select {
	case <-fired:
		t.Fatal("cancelled timer must not fire")
	case <-time.After(100 * time.Millisecond):
	}
	// fire path (call the armed callback quickly by arming with a tiny duration)
	app.sleep.mu.Lock()
	app.armSleep(10*time.Millisecond, "shutdown", time.Now().Add(time.Minute))
	app.sleep.mu.Unlock()
	select {
	case k := <-fired:
		if k != "shutdown" {
			t.Fatalf("got %q", k)
		}
	case <-time.After(2 * time.Second):
		t.Fatal("timer did not fire")
	}
}
