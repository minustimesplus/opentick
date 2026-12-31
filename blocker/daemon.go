package main

import (
	"bufio"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"net"
	"os"
	"os/signal"
	"os/user"
	"path/filepath"
	"strconv"
	"strings"
	"syscall"
	"time"
)

const (
	stateDir    = "/var/lib/opentick-blocker"
	statePath   = stateDir + "/state.json"
	runDir      = "/run/opentick-blocker"
	socketPath  = runDir + "/control.sock"
	hostsPath   = "/etc/hosts"
	maxRequest  = 512 << 10
	maxClients  = 4
	minOwnerUID = 1000
)

var logf = log.New(os.Stderr, "", 0).Printf

type systemClock struct{ bootID string }

func newSystemClock() (systemClock, error) {
	b, err := os.ReadFile("/proc/sys/kernel/random/boot_id")
	if err != nil {
		return systemClock{}, err
	}
	return systemClock{strings.TrimSpace(string(b))}, nil
}

func (systemClock) Now() time.Time { return time.Now().Round(0) }

// SinceBoot also counts time spent asleep.
func (systemClock) SinceBoot() time.Duration {
	const clockBoottime = 7
	var ts syscall.Timespec
	if err := clockGettime(clockBoottime, &ts); err != nil {
		panic(err)
	}
	return time.Duration(ts.Nano())
}

// Synchronized is whether the network confirmed the clock since the last boot.
func (systemClock) Synchronized() bool {
	const staUnsync = 0x40
	var tx syscall.Timex
	_, err := syscall.Adjtimex(&tx)
	return err == nil && tx.Status&staUnsync == 0
}

func (c systemClock) BootID() string { return c.bootID }

func homeOf(uid uint32) string {
	u, err := user.LookupId(strconv.FormatUint(uint64(uid), 10))
	if err != nil || !filepath.IsAbs(u.HomeDir) {
		return ""
	}
	return u.HomeDir
}

func loadState(path string) (state, error) {
	var st state
	b, err := os.ReadFile(path)
	if errors.Is(err, os.ErrNotExist) {
		return st, nil
	}
	if err != nil {
		return st, err
	}
	if err := json.Unmarshal(b, &st); err != nil {
		return state{}, fmt.Errorf("reading %s: %w", path, err)
	}
	return st, nil
}

func saveState(path string) func(state) error {
	return func(st state) error {
		b, err := json.Marshal(st)
		if err != nil {
			return err
		}
		return writeFile(path, b, 0o600)
	}
}

func runDaemon(owner uint32) error {
	c, err := newSystemClock()
	if err != nil {
		return err
	}
	st, err := loadState(statePath)
	if err != nil {
		var syntax *json.SyntaxError
		var kind *json.UnmarshalTypeError
		if !errors.As(err, &syntax) && !errors.As(err, &kind) {
			// Perhaps readable next time: systemd tries again, and no lock is lost.
			return err
		}
		// Keep the broken file for a look, but keep working.
		logf("%v; starting with no block lists", err)
		_ = os.Rename(statePath, statePath+".broken")
	}
	e := newEngine(st, c, saveState(statePath))

	g, err := newGuard(owner, e.report)
	if err != nil {
		logf("blocked apps can only be closed, not kept from starting: %v", err)
	}
	e.setGuarded(g != nil)

	listener, err := listen(owner)
	if err != nil {
		return err
	}
	kick := make(chan struct{}, 1)
	go serve(listener, owner, e, kick)

	stop := make(chan os.Signal, 1)
	signal.Notify(stop, syscall.SIGTERM, syscall.SIGINT)
	enforce(e, g, owner, kick, stop)
	// Blocks stay in place while the service is down; it picks them up again.
	return listener.Close()
}

func enforce(e *engine, g *guard, owner uint32, kick <-chan struct{}, stop <-chan os.Signal) {
	c := &closer{
		owner:     owner,
		asked:     map[int]time.Time{},
		announced: map[string]time.Time{},
		report:    e.report,
	}
	sites := &siteBlocker{
		hostsPath: hostsPath,
		owner:     owner,
		// Clean up after a block that ended while we were not running.
		active: true,
	}
	// Lookups, firewall changes and searching folders can be slow, and must not
	// keep apps from being closed.
	sitesWork := worker(sites.apply)
	var guardWork func([]*matcher)
	if g != nil {
		guardWork = worker(g.update)
	}
	ticker := time.NewTicker(time.Second)
	defer ticker.Stop()
	var lastGuard time.Time
	kicked := true
	for {
		now, err := e.current()
		if err != nil {
			logf("%v", err)
		}
		var matchers []*matcher
		for _, t := range now.Apps {
			matchers = append(matchers, newMatcher(t))
		}
		c.sweep(now.Now, matchers)
		// After a change, when a block ran out, and now and then for updated apps.
		if g != nil && (kicked || len(matchers) == 0 || time.Since(lastGuard) > 15*time.Second) {
			guardWork(matchers)
			lastGuard = time.Now()
		}
		sitesWork(now.Sites)
		if g == nil || time.Now().Unix()-g.alive.Load() < 10 {
			notify("WATCHDOG=1")
		}

		kicked = false
		select {
		case <-stop:
			return
		case <-kick:
			kicked = true
		case <-ticker.C:
		}
	}
}

// worker runs fn in the background, one call at a time, always with the latest value.
func worker[T any](fn func(T)) func(T) {
	next := make(chan T, 1)
	go func() {
		for v := range next {
			fn(v)
		}
	}()
	return func(v T) {
		select {
		case <-next:
		default:
		}
		next <- v
	}
}

// notify tells systemd that the service still works.
func notify(msg string) {
	name := os.Getenv("NOTIFY_SOCKET")
	if name == "" {
		return
	}
	conn, err := net.Dial("unixgram", name)
	if err != nil {
		return
	}
	defer conn.Close()
	_, _ = conn.Write([]byte(msg))
}

// ─── Control socket ──────────────────────────────────────────────────

func listen(owner uint32) (*net.UnixListener, error) {
	if err := os.Remove(socketPath); err != nil && !errors.Is(err, os.ErrNotExist) {
		return nil, err
	}
	old := syscall.Umask(0o177)
	l, err := net.ListenUnix("unix", &net.UnixAddr{Name: socketPath, Net: "unix"})
	syscall.Umask(old)
	if err != nil {
		return nil, err
	}
	if err := os.Chown(socketPath, int(owner), -1); err != nil {
		l.Close()
		return nil, err
	}
	return l, nil
}

type request struct {
	Op       string     `json:"op"`
	ID       string     `json:"id"`
	List     *listInput `json:"list"`
	Minutes  int        `json:"minutes"`
	Until    time.Time  `json:"until"`
	Password string     `json:"password"`
	Text     string     `json:"text"`
}

type response struct {
	Error  string      `json:"error,omitempty"`
	ID     string      `json:"id,omitempty"`
	Status *statusView `json:"status,omitempty"`
}

func serve(l *net.UnixListener, owner uint32, e *engine, kick chan<- struct{}) {
	slots := make(chan struct{}, maxClients)
	for {
		conn, err := l.AcceptUnix()
		if errors.Is(err, net.ErrClosed) {
			return
		}
		if err != nil {
			time.Sleep(100 * time.Millisecond)
			continue
		}
		slots <- struct{}{}
		go func() {
			defer func() { <-slots }()
			defer conn.Close()
			_ = conn.SetDeadline(time.Now().Add(15 * time.Second))
			// The socket's mode already says so; this holds even if that is changed.
			if uid, err := peerUID(conn); err != nil || (uid != owner && uid != 0) {
				return
			}
			res, changed := handle(conn, e)
			if changed {
				select {
				case kick <- struct{}{}:
				default:
				}
			}
			_ = json.NewEncoder(conn).Encode(res)
		}()
	}
}

func peerUID(conn *net.UnixConn) (uint32, error) {
	raw, err := conn.SyscallConn()
	if err != nil {
		return 0, err
	}
	var cred *syscall.Ucred
	var credErr error
	err = raw.Control(func(fd uintptr) {
		cred, credErr = syscall.GetsockoptUcred(int(fd), syscall.SOL_SOCKET, syscall.SO_PEERCRED)
	})
	if err := errors.Join(err, credErr); err != nil {
		return 0, err
	}
	return cred.Uid, nil
}

// handle answers one line of JSON with the new status, also after an error.
func handle(r io.Reader, e *engine) (res response, changed bool) {
	line, err := bufio.NewReader(io.LimitReader(r, maxRequest)).ReadBytes('\n')
	if err != nil {
		return response{Error: "bad_request"}, false
	}
	var req request
	dec := json.NewDecoder(strings.NewReader(string(line)))
	dec.DisallowUnknownFields()
	if err := dec.Decode(&req); err != nil {
		return response{Error: "bad_request"}, false
	}
	switch req.Op {
	case "status":
	case "save":
		if req.List == nil {
			return response{Error: "bad_request"}, false
		}
		res.ID, err = e.save(*req.List)
	case "delete":
		err = e.remove(req.ID)
	case "on":
		err = e.on(req.ID, req.Minutes)
	case "off":
		err = e.off(req.ID, req.Password, req.Text)
	case "request_unlock":
		err = e.requestUnlock(req.ID)
	case "focus_start":
		err = e.focusStart(req.Until)
	case "focus_stop":
		err = e.focusStop()
	default:
		return response{Error: "bad_request"}, false
	}
	if err != nil {
		res.Error = err.Error()
	}
	st := e.status()
	res.Status = &st
	return res, req.Op != "status"
}
