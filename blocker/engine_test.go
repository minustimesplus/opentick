package main

import (
	"encoding/json"
	"fmt"
	"strings"
	"testing"
	"time"
)

type fakeClock struct {
	now      time.Time
	boot     time.Duration
	id       string
	saved    state
	unsynced bool
}

func (c *fakeClock) Now() time.Time           { return c.now }
func (c *fakeClock) SinceBoot() time.Duration { return c.boot }
func (c *fakeClock) BootID() string           { return c.id }
func (c *fakeClock) Synchronized() bool       { return !c.unsynced }
func (c *fakeClock) pass(d time.Duration)     { c.now = c.now.Add(d); c.boot += d }

func setup(t *testing.T, edit func(*listInput)) (*engine, *fakeClock, string) {
	t.Helper()
	c := &fakeClock{
		now:  time.Date(2026, 12, 31, 12, 0, 0, 0, time.UTC),
		boot: time.Hour,
		id:   "boot-1",
	}
	e := newEngine(state{}, c, func(st state) error {
		// Like on disk: later changes in memory must not show up here.
		b, err := json.Marshal(st)
		if err != nil {
			return err
		}
		c.saved = state{}
		return json.Unmarshal(b, &c.saved)
	})
	in := listInput{
		Name:  "Social",
		Sites: []string{"reddit.com"},
	}
	if edit != nil {
		edit(&in)
	}
	id, err := e.save(in)
	if err != nil {
		t.Fatal(err)
	}
	return e, c, id
}

func want(t *testing.T, got, expected error) {
	t.Helper()
	if got != expected {
		t.Fatalf("got error %v, want %v", got, expected)
	}
}

func active(e *engine) bool { return e.status().Lists[0].Active != nil }

func TestUnlockedBlock(t *testing.T) {
	e, c, id := setup(t, nil)
	want(t, e.on(id, 30), nil)
	want(t, e.off(id, "", ""), nil)
	if active(e) {
		t.Fatal("still on")
	}
	want(t, e.on(id, 30), nil)
	c.pass(29 * time.Minute)
	if !active(e) {
		t.Fatal("ended early")
	}
	c.pass(time.Minute)
	if active(e) {
		t.Fatal("did not end")
	}
}

func TestTimerLock(t *testing.T) {
	e, c, id := setup(t, func(in *listInput) { in.Locks.Timer = true })
	want(t, e.on(id, 0), errNeedsEnd)
	want(t, e.on(id, 60), nil)
	want(t, e.off(id, "", ""), errLockedTimer)
	// Turning it on again must neither shorten it nor make it endless.
	want(t, e.on(id, 1), nil)
	want(t, e.on(id, 0), errNeedsEnd)
	c.pass(59 * time.Minute)
	if !active(e) {
		t.Fatal("shortened")
	}
}

func TestClockChangesDoNotEndBlocks(t *testing.T) {
	e, c, id := setup(t, func(in *listInput) {
		in.Locks.Timer = true
	})
	want(t, e.on(id, 60), nil)
	c.now = c.now.Add(24 * time.Hour)
	if !active(e) {
		t.Fatal("setting the clock forward ended the block")
	}
	// The same while the service was not running.
	c.now = c.now.Add(24 * time.Hour)
	e = newEngine(c.saved, c, func(state) error { return nil })
	if !active(e) {
		t.Fatal("setting the clock forward during a service restart ended the block")
	}
	c.pass(61 * time.Minute)
	if active(e) {
		t.Fatal("did not end after the real time")
	}
}

func TestRestartLock(t *testing.T) {
	e, c, id := setup(t, func(in *listInput) { in.Locks.Restart = true })
	want(t, e.on(id, 0), nil)
	want(t, e.off(id, "", ""), errLockedRestart)
	c.id = "boot-2"
	c.boot = time.Minute
	e = newEngine(c.saved, c, func(state) error { return nil })
	if !active(e) {
		t.Fatal("a restart only unlocks the block, it does not end it")
	}
	want(t, e.off(id, "", ""), nil)
}

func TestDelayLock(t *testing.T) {
	e, c, id := setup(t, func(in *listInput) { in.Locks.DelayMinutes = 2 })
	want(t, e.on(id, 0), nil)
	want(t, e.off(id, "", ""), errLockedDelay)
	want(t, e.requestUnlock(id), nil)
	c.pass(119 * time.Second)
	// Asking again does not restart the wait.
	want(t, e.requestUnlock(id), nil)
	want(t, e.off(id, "", ""), errLockedDelay)
	c.pass(time.Second)
	want(t, e.off(id, "", ""), nil)

	// An unused unlock runs out.
	want(t, e.on(id, 0), nil)
	want(t, e.requestUnlock(id), nil)
	c.pass(2*time.Minute + unlockWindow + time.Second)
	want(t, e.off(id, "", ""), errLockedDelay)
}

func TestRandomTextLock(t *testing.T) {
	e, _, id := setup(t, func(in *listInput) { in.Locks.RandomText = 40 })
	want(t, e.on(id, 0), nil)
	text := e.status().Lists[0].Active.Challenge
	if len(text) != 40 {
		t.Fatalf("challenge %q", text)
	}
	want(t, e.off(id, "", ""), errWrongText)
	want(t, e.off(id, "", text), nil)
}

func TestPasswordLock(t *testing.T) {
	e, c, id := setup(t, func(in *listInput) {
		in.Locks.HasPassword = true
		in.Locks.Password = "correct horse"
	})
	want(t, e.on(id, 0), nil)
	for range freeAttempts {
		want(t, e.off(id, "wrong", ""), errWrongPassword)
	}
	want(t, e.off(id, "correct horse", ""), errThrottled)
	c.pass(31 * time.Second)
	want(t, e.off(id, "correct horse", ""), nil)
}

func TestLocksCombine(t *testing.T) {
	e, c, id := setup(t, func(in *listInput) {
		in.Locks.HasPassword = true
		in.Locks.Password = "1234"
		in.Locks.DelayMinutes = 1
	})
	want(t, e.on(id, 0), nil)
	want(t, e.off(id, "1234", ""), errLockedDelay)
	want(t, e.requestUnlock(id), nil)
	c.pass(time.Minute)
	want(t, e.off(id, "nope", ""), errWrongPassword)
	want(t, e.off(id, "1234", ""), nil)
}

func TestLockedBlockOnlyGetsStricter(t *testing.T) {
	e, _, id := setup(t, func(in *listInput) { in.Locks.Restart = true })
	want(t, e.on(id, 0), nil)
	edit := func(fn func(*listInput)) error {
		in := listInput{
			ID:    id,
			Name:  "Social",
			Sites: []string{"reddit.com"},
		}
		in.Locks.Restart = true
		fn(&in)
		_, err := e.save(in)
		return err
	}
	want(t, edit(func(in *listInput) { in.Sites = nil }), errLockedEdit)
	want(t, edit(func(in *listInput) { in.Locks.Restart = false }), errLockedEdit)
	want(t, edit(func(in *listInput) { in.Focus = true }), errLockedEdit)
	want(t, edit(func(in *listInput) { in.Sites = append(in.Sites, "x.com") }), nil)
	want(t, e.remove(id), errLockedEdit)
}

func TestLocksAddedWhileRunningCanBeOpened(t *testing.T) {
	e, _, id := setup(t, nil)
	want(t, e.on(id, 0), nil)
	in := listInput{
		ID:   id,
		Name: "Social",
	}
	in.Locks.Timer = true
	_, err := e.save(in)
	want(t, err, errNeedsEnd)
	in.Locks.Timer = false
	in.Locks.RandomText = 8
	_, err = e.save(in)
	want(t, err, nil)
	want(t, e.off(id, "", ""), errWrongText)
	want(t, e.off(id, "", e.status().Lists[0].Active.Challenge), nil)
}

func TestFocusSession(t *testing.T) {
	e, c, id := setup(t, func(in *listInput) { in.Focus = true })
	want(t, e.focusStart(c.now.Add(25*time.Minute)), nil)
	if !active(e) {
		t.Fatal("not on")
	}
	want(t, e.focusStop(), nil)
	if active(e) {
		t.Fatal("still on")
	}
	// A block turned on by hand is not the timer's to end.
	want(t, e.on(id, 0), nil)
	want(t, e.focusStart(c.now.Add(25*time.Minute)), nil)
	want(t, e.focusStop(), nil)
	if !active(e) {
		t.Fatal("the timer ended a manual block")
	}
}

func TestStoppingTheTimerDoesNotOpenLocks(t *testing.T) {
	e, c, _ := setup(t, func(in *listInput) {
		in.Focus = true
		in.Locks.DelayMinutes = 2
	})
	want(t, e.focusStart(c.now.Add(25*time.Minute)), nil)
	want(t, e.focusStop(), nil)
	want(t, e.focusStart(c.now.Add(time.Minute)), nil)
	c.pass(24 * time.Minute)
	if !active(e) {
		t.Fatal("ended early")
	}
	c.pass(time.Minute)
	if active(e) {
		t.Fatal("did not end with the pomo")
	}
}

func TestPasswordHashStaysInside(t *testing.T) {
	e, _, id := setup(t, func(in *listInput) {
		in.Locks.HasPassword = true
		in.Locks.Password = "secret"
	})
	res, _ := handle(strings.NewReader(`{"op":"status"}`+"\n"), e)
	if !res.Status.Lists[0].Locks.HasPassword {
		t.Fatal("lock not shown")
	}
	// Saving without typing the password again keeps it.
	in := listInput{
		ID:   id,
		Name: "Renamed",
	}
	in.Locks.HasPassword = true
	_, err := e.save(in)
	want(t, err, nil)
	want(t, e.on(id, 0), nil)
	want(t, e.off(id, "secret", ""), nil)
}

func TestHandleRejectsJunk(t *testing.T) {
	e, _, _ := setup(t, nil)
	for _, line := range []string{
		"",
		"{}\n",
		`{"op":"status"}`,
		`{"op":"nope"}` + "\n",
		`{"op":"status","extra":1}` + "\n",
		`{"op":"save"}` + "\n",
		strings.Repeat("a", maxRequest+1) + "\n",
	} {
		if res, _ := handle(strings.NewReader(line), e); res.Error != "bad_request" {
			t.Errorf("%.40q: %+v", line, res)
		}
	}
}

func restart(c *fakeClock) *engine {
	c.id += "+"
	c.boot = time.Minute
	return newEngine(c.saved, c, func(st state) error {
		c.saved = st
		return nil
	})
}

func TestWrongClockAfterABootDoesNotMoveTheEnd(t *testing.T) {
	for _, wrong := range []time.Duration{11 * time.Hour, -9 * time.Hour} {
		e, c, id := setup(t, func(in *listInput) { in.Locks.Timer = true })
		want(t, e.on(id, 600), nil)
		right := c.now
		c.now = right.Add(wrong)
		c.unsynced = true
		e = restart(c)
		if !active(e) {
			t.Fatal("a wrong clock ended the block")
		}
		c.now = right
		c.unsynced = false
		if !active(e) {
			t.Fatal("ended when the clock was corrected")
		}
		c.pass(599 * time.Minute)
		if !active(e) {
			t.Fatal("ended early")
		}
		c.pass(2 * time.Minute)
		if active(e) {
			t.Fatal("ended late")
		}
	}
}

func TestBlocksEndWithoutANetworkToo(t *testing.T) {
	e, c, id := setup(t, nil)
	want(t, e.on(id, 5), nil)
	c.unsynced = true
	e = restart(c)
	c.pass(clockPatience + time.Minute)
	if active(e) {
		t.Fatal("never ended")
	}
}

func TestStatusDoesNotSwallowClockChanges(t *testing.T) {
	e, c, id := setup(t, func(in *listInput) { in.Locks.Timer = true })
	want(t, e.on(id, 60), nil)
	c.now = c.now.Add(24 * time.Hour)
	e.status()
	if _, err := e.current(); err != nil {
		t.Fatal(err)
	}
	if e = restart(c); !active(e) {
		t.Fatal("the block ended")
	}
}

func TestSizeIsLimitedAcrossLists(t *testing.T) {
	e, _, _ := setup(t, nil)
	in := listInput{Name: "Big"}
	for i := range maxSites {
		in.Sites = append(in.Sites, fmt.Sprintf("s%d.com", i))
	}
	_, err := e.save(in)
	want(t, err, errTooMany)
}
