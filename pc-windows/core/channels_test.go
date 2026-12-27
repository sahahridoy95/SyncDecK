package core

import "testing"

func TestParseM3U(t *testing.T) {
	got := parseM3U("#EXTM3U\r\n#EXTINF:-1,Radio One\r\nhttp://x/a\r\nfile:///etc/passwd\r\njavascript:alert(1)\r\nhttps://x/b.m3u8\r\n", 10)
	if len(got) != 2 || got[0].Name != "Radio One" || got[1].Name != "b.m3u8" {
		t.Fatal(got)
	}
}
