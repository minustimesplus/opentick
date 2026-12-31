package main

import (
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

const sleeperEnv = "BLOCKER_TEST_SLEEPER"

// The test program doubles as the harmless program that gets closed.
func TestMain(m *testing.M) {
	if os.Getenv(sleeperEnv) != "" {
		time.Sleep(time.Minute)
		return
	}
	os.Exit(m.Run())
}

func TestRuleValidation(t *testing.T) {
	for r, ok := range map[rule]bool{
		{ruleExe, "/opt/steam/steam"}:          true,
		{ruleDir, "/opt/discord"}:              true,
		{ruleDir, "/home/me/Games/thing"}:      true,
		{ruleFlatpak, "app.zen_browser.zen"}:   true,
		{ruleExe, "/usr/bin/sudo"}:             false,
		{ruleExe, "/usr/sbin/lightdm-session"}: false,
		{ruleExe, "/etc/X11/Xsession"}:         false,
		{ruleExe, "/usr/bin/csd-power"}:        false,
		{ruleDir, "/usr/lib/xorg"}:             false,
		{ruleDir, "/etc/X11"}:                  false,
		{ruleExe, "/bin/bash"}:                 false,
		{ruleExe, "/usr/bin/python3.14"}:       false,
		{ruleExe, "/opt/OpenTick/opentick"}:    false,
		{ruleExe, "relative"}:                  false,
		{ruleExe, "/opt/a/../../usr/bin/sudo"}: false,
		{ruleExe, "/opt/a\nb"}:                 false,
		{ruleDir, "/"}:                         false,
		{ruleDir, "/usr"}:                      false,
		{ruleDir, "/usr/bin"}:                  false,
		{ruleDir, "/home/me"}:                  false,
		{ruleDir, "/opt/OpenTick"}:             false,
		{ruleDir, "/var/lib/flatpak"}:          false,
		{ruleFlatpak, "../../etc"}:             false,
		{ruleFlatpak, "zen"}:                   false,
		{"other", "/opt/x/y"}:                  false,
	} {
		if err := r.validate(); (err == nil) != ok {
			t.Errorf("%v: %v", r, err)
		}
	}
}

func TestSymlinkToProtectedProgramIsIgnored(t *testing.T) {
	link := filepath.Join(t.TempDir(), "game")
	if err := os.Symlink("/bin/sh", link); err != nil {
		t.Fatal(err)
	}
	r := rule{ruleExe, link}
	if err := r.validate(); err != nil {
		t.Fatal(err)
	}
	if m := newMatcher(target{Rules: []rule{r}}); len(m.files)+len(m.paths) != 0 {
		t.Fatalf("%+v", m)
	}
}

func TestFlatpakFromCgroup(t *testing.T) {
	for in, id := range map[string]string{
		"0::/user.slice/user-1000.slice/user@1000.service/app.slice/app-flatpak-app.zen_browser.zen-1234.scope\n": "app.zen_browser.zen",
		"0::/user.slice/user-1000.slice/user@1000.service/app.slice/app-flatpak-org.foo.a\\x2db-77.scope/child\n": "org.foo.a-b",
		"0::/user.slice/user-1000.slice/session-2.scope\n":                                                        "",
	} {
		if got := flatpakFromCgroup(in); got != id {
			t.Errorf("%q: got %q", in, got)
		}
	}
}

func TestSweepClosesOnlyBlockedPrograms(t *testing.T) {
	dir := filepath.Join(t.TempDir(), "app")
	if err := os.Mkdir(dir, 0o755); err != nil {
		t.Fatal(err)
	}
	self, err := os.ReadFile("/proc/self/exe")
	if err != nil {
		t.Fatal(err)
	}
	start := func(path string) (*exec.Cmd, chan error) {
		if err := os.WriteFile(path, self, 0o755); err != nil {
			t.Fatal(err)
		}
		cmd := exec.Command(path)
		cmd.Env = []string{sleeperEnv + "=1"}
		if err := cmd.Start(); err != nil {
			t.Fatal(err)
		}
		done := make(chan error, 1)
		go func() { done <- cmd.Wait() }()
		t.Cleanup(func() { cmd.Process.Kill() })
		return cmd, done
	}
	_, blocked := start(filepath.Join(dir, "game"))
	_, other := start(filepath.Join(filepath.Dir(dir), "editor"))

	var events []string
	c := &closer{
		owner:     uint32(os.Getuid()),
		asked:     map[int]time.Time{},
		announced: map[string]time.Time{},
		report:    func(kind, app string) { events = append(events, kind+" "+app) },
	}
	now := time.Now()
	m := newMatcher(target{
		Name:    "Game",
		Rules:   []rule{{ruleDir, dir}},
		CloseAt: now.Add(time.Second),
	})
	c.sweep(now, []*matcher{m})
	c.sweep(now, []*matcher{m})
	// Another list that only just started must not put it off.
	fresh := *m
	fresh.CloseAt = now.Add(time.Hour)
	c.sweep(now.Add(time.Second), []*matcher{&fresh, m})
	select {
	case <-blocked:
	case <-time.After(3 * time.Second):
		t.Fatal("not closed")
	}
	select {
	case <-other:
		t.Fatal("closed the wrong program")
	case <-time.After(100 * time.Millisecond):
	}
	if got := strings.Join(events, ","); got != "closing Game,closed Game" {
		t.Fatal(got)
	}
}

func TestOnlyMenuProgramsBelowUsr(t *testing.T) {
	bin := t.TempDir()
	_ = os.WriteFile(filepath.Join(bin, "game"), []byte("#!/bin/sh\n"), 0o755)
	m := readMenu(nil)
	m.add("[Desktop Entry]\nExec=" + bin + "/game %U\n[Desktop Action x]\nExec=/bin/ls\n")
	m.add("[Desktop Entry]\nNoDisplay=true\nExec=/usr/bin/env\n")
	if len(m.files) != 1 {
		t.Fatalf("%+v", m)
	}
	for _, path := range []string{"/usr/bin/run-parts", "/usr/bin/true", "/usr/bin/ls"} {
		if err := (rule{ruleExe, path}).checkTarget(); err == nil {
			if _, statErr := os.Stat(path); statErr == nil {
				t.Errorf("%s can be blocked", path)
			}
		}
	}
}

func TestAppsWithTheirOwnInterpreter(t *testing.T) {
	m := &matcher{
		dirs:     []string{"/opt/idea"},
		flatpaks: map[string]bool{"org.foo.Bar": true},
	}
	for p, ok := range map[process]bool{
		{exe: "/opt/idea/jbr/bin/java"}:                       true,
		{exe: "/usr/bin/java"}:                                false,
		{exe: "/usr/bin/python3", script: "/opt/idea/run.py"}: true,
		{exe: "/usr/bin/python3", flatpak: "org.foo.Bar"}:     true,
		{exe: "/usr/bin/python3", flatpak: "org.foo.Other"}:   false,
	} {
		if m.matches(&p) != ok {
			t.Errorf("%+v", p)
		}
	}
}
