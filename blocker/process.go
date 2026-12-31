package main

import (
	"bytes"
	"errors"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"syscall"
	"time"
)

const killAfter = 5 * time.Second

type process struct {
	pid  int
	ppid int
	exe  string
	id   fileID
	// script is the file an interpreter runs.
	script   string
	flatpak  string
	appImage string
}

func readSome(path string, limit int64) []byte {
	f, err := os.Open(path)
	if err != nil {
		return nil
	}
	defer f.Close()
	b, _ := io.ReadAll(io.LimitReader(f, limit))
	return b
}

func processOwner(pid int) (uint32, error) {
	var st syscall.Stat_t
	if err := syscall.Stat(fmt.Sprintf("/proc/%d", pid), &st); err != nil {
		return 0, err
	}
	return st.Uid, nil
}

// readProcess describes a process of the owner, or returns nil for any other.
func readProcess(pid int, owner uint32) *process {
	if uid, err := processOwner(pid); err != nil || uid != owner {
		return nil
	}
	dir := fmt.Sprintf("/proc/%d/", pid)
	exe, err := os.Readlink(dir + "exe")
	if err != nil {
		return nil
	}
	p := &process{
		pid: pid,
		// An app updated while it runs.
		exe: strings.TrimSuffix(exe, " (deleted)"),
	}
	var st syscall.Stat_t
	if syscall.Stat(dir+"exe", &st) == nil {
		p.id = fileID{uint64(st.Dev), st.Ino}
	}
	// The name in parentheses can contain anything, so read from its end.
	stat := string(readSome(dir+"stat", 4096))
	if i := strings.LastIndexByte(stat, ')'); i >= 0 {
		if fields := strings.Fields(stat[i+1:]); len(fields) > 1 {
			p.ppid, _ = strconv.Atoi(fields[1])
		}
	}
	if interpreter.MatchString(filepath.Base(p.exe)) {
		args := bytes.Split(readSome(dir+"cmdline", 8192), []byte{0})
		if len(args) > 1 && filepath.IsAbs(string(args[1])) {
			p.script = filepath.Clean(string(args[1]))
		}
	}
	p.flatpak = flatpakFromCgroup(string(readSome(dir+"cgroup", 8192)))
	if strings.HasPrefix(p.exe, "/tmp/.mount_") {
		for kv := range bytes.SplitSeq(readSome(dir+"environ", 1<<20), []byte{0}) {
			if v, ok := bytes.CutPrefix(kv, []byte("APPIMAGE=")); ok {
				p.appImage = string(v)
			}
		}
	}
	return p
}

// flatpakFromCgroup reads the app from .../app-flatpak-<escaped id>-<instance>.scope.
func flatpakFromCgroup(cgroup string) string {
	_, rest, ok := strings.Cut(cgroup, "/app-flatpak-")
	if !ok {
		return ""
	}
	unit, _, ok := strings.Cut(rest, ".scope")
	i := strings.LastIndexByte(unit, '-')
	if !ok || i < 0 || strings.ContainsRune(unit, '/') {
		return ""
	}
	return strings.ReplaceAll(unit[:i], `\x2d`, "-")
}

// closer closes running blocked apps: politely first, then for good.
type closer struct {
	owner uint32
	asked map[int]time.Time
	// Apps whose closing was announced, by name, for this activation.
	announced map[string]time.Time
	report    func(kind, app string)
}

func (c *closer) sweep(now time.Time, matchers []*matcher) {
	if len(matchers) == 0 {
		clear(c.asked)
		clear(c.announced)
		return
	}
	entries, err := os.ReadDir("/proc")
	if err != nil {
		return
	}
	found := map[int]*matcher{}
	parents := map[int]int{}
	for _, entry := range entries {
		pid, err := strconv.Atoi(entry.Name())
		if err != nil {
			continue
		}
		p := readProcess(pid, c.owner)
		if p == nil {
			continue
		}
		for _, m := range matchers {
			// The list that has waited longest decides, so that switching another
			// one off and on does not keep an app open.
			if best := found[pid]; (best == nil || m.CloseAt.Before(best.CloseAt)) && m.matches(p) {
				found[pid] = m
				parents[pid] = p.ppid
			}
		}
	}
	for pid := range c.asked {
		if found[pid] == nil {
			delete(c.asked, pid)
		}
	}
	for pid, m := range found {
		if now.Before(m.CloseAt) {
			if !c.announced[m.Name].Equal(m.CloseAt) {
				c.announced[m.Name] = m.CloseAt
				c.report("closing", m.Name)
			}
			continue
		}
		asked, ok := c.asked[pid]
		sig := syscall.SIGTERM
		switch {
		case !ok:
			c.asked[pid] = time.Now()
			// Helpers go down with their main process, which can then still save its session.
			if found[parents[pid]] != nil {
				continue
			}
		case time.Since(asked) >= killAfter:
			sig = syscall.SIGKILL
		default:
			continue
		}
		if c.signal(pid, m, sig) == nil && sig == syscall.SIGTERM {
			c.report("closed", m.Name)
		}
	}
}

// signal pins the process before checking it again, so a reused PID can never
// be hit: os.FindProcess holds a pidfd.
func (c *closer) signal(pid int, m *matcher, sig os.Signal) error {
	proc, err := os.FindProcess(pid)
	if err != nil {
		return err
	}
	defer proc.Release()
	if p := readProcess(pid, c.owner); p == nil || !m.matches(p) {
		return errors.New("gone")
	}
	return proc.Signal(sig)
}
