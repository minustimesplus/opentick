package main

import (
	"net/netip"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"testing"
)

func TestNormalizeSite(t *testing.T) {
	for in, site := range map[string]string{
		"Reddit.com":            "reddit.com",
		"www.youtube.com.":      "youtube.com",
		"news.ycombinator.com":  "news.ycombinator.com",
		"xn--bcher-kva.example": "xn--bcher-kva.example",
	} {
		if got, err := normalizeSite(in); got != site || err != nil {
			t.Errorf("%q: %q, %v", in, got, err)
		}
	}
	for _, in := range []string{
		"",
		"localhost",
		"1.2.3.4",
		"a.localhost",
		"reddit.com evil.com",
		"reddit.com\n1.2.3.4 bank.com",
		"reddit.com#",
		"http://reddit.com",
		strings.Repeat("a.", 130) + "com",
	} {
		if got, err := normalizeSite(in); err == nil {
			t.Errorf("%q accepted as %q", in, got)
		}
	}
}

func TestHostsRoundTrip(t *testing.T) {
	path := filepath.Join(t.TempDir(), "hosts")
	original := "127.0.0.1 localhost\n\n# mine\n10.0.0.1 nas"
	if err := os.WriteFile(path, []byte(original), 0o644); err != nil {
		t.Fatal(err)
	}
	read := func() string {
		b, err := os.ReadFile(path)
		if err != nil {
			t.Fatal(err)
		}
		return string(b)
	}
	for range 2 {
		if err := updateHosts(path, []string{"reddit.com"}); err != nil {
			t.Fatal(err)
		}
	}
	if got := read(); !strings.HasPrefix(got, original+"\n") || strings.Count(got, "0.0.0.0 reddit.com ") != 1 || !strings.Contains(got, ":: reddit.com ") {
		t.Fatal(got)
	}
	if err := updateHosts(path, nil); err != nil {
		t.Fatal(err)
	}
	if got := read(); got != original+"\n" {
		t.Fatalf("%q", got)
	}
}

func TestHostsWithoutEndMarkerKeepsForeignLines(t *testing.T) {
	broken := "127.0.0.1 localhost\n" + hostsBegin + "\n0.0.0.0 reddit.com # opentick\n10.0.0.1 nas\n"
	if got := string(renderHosts([]byte(broken), nil)); got != "127.0.0.1 localhost\n10.0.0.1 nas\n" {
		t.Fatalf("%q", got)
	}
}

func TestExpandSites(t *testing.T) {
	got := expandSites([]string{"youtube.com", "youtube.com"})
	for _, host := range []string{"youtube.com", "www.youtube.com", "m.youtube.com", "youtu.be"} {
		if !slices.Contains(got, host) {
			t.Errorf("%s missing", host)
		}
	}
	if len(slices.Compact(slices.Clone(got))) != len(got) {
		t.Error("duplicates")
	}
}

func TestOnlyTheOwnersConnectionsAreDropped(t *testing.T) {
	table := `  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode
   0: 0500000A:D431 01020304:01BB 01 00000000:00000000 00:00000000 00000000  1000        0 1 1
   1: 0500000A:D432 01020304:01BB 01 00000000:00000000 00:00000000 00000000  1001        0 2 1
   2: 0500000A:D433 09020304:01BB 01 00000000:00000000 00:00000000 00000000  1000        0 3 1
`
	got := ownedConnections("tcp", table, 1000, []netip.Addr{netip.MustParseAddr("4.3.2.1")})
	if len(got) != 1 || got[0].remote.String() != "4.3.2.1:443" || got[0].local.String() != "10.0.0.5:54321" {
		t.Fatalf("%+v", got)
	}
}
