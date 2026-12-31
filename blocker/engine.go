package main

import (
	"crypto/pbkdf2"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/base64"
	"encoding/hex"
	"errors"
	"fmt"
	"math/big"
	"slices"
	"strconv"
	"strings"
	"sync"
	"time"
)

const (
	sourceManual = "manual"
	sourceFocus  = "focus"

	maxLists = 50
	// Across all lists: each site becomes some twenty lines in the hosts file.
	maxSites        = 2000
	maxApps         = 200
	maxRules        = 10
	maxDelayMinutes = 24 * 60
	maxRandomText   = 500
	// The longest a block can run by itself, so a slip of the keyboard cannot
	// lock someone out of their browser for a year.
	maxMinutes = 30 * 24 * 60
	// Focus sessions keep renewing this, so blocking ends soon after the app is gone.
	maxFocusMinutes = 4 * 60

	// Apps that are already open get this long before they are closed.
	closeGrace = 10 * time.Second
	// How long a waited-for unlock can be used.
	unlockWindow = 10 * time.Minute

	freeAttempts = 5
	pbkdf2Rounds = 600_000

	clockTolerance = 2 * time.Second
	// How long after a boot to wait for the network to confirm the clock.
	clockPatience = 10 * time.Minute
	maxEvents     = 20
)

// codeError reaches the app as a stable code it can translate.
type codeError string

func (e codeError) Error() string { return string(e) }

const (
	errNotFound      = codeError("not_found")
	errLockedTimer   = codeError("locked_timer")
	errLockedRestart = codeError("locked_restart")
	errLockedDelay   = codeError("locked_delay")
	errWrongPassword = codeError("wrong_password")
	errWrongText     = codeError("wrong_text")
	errThrottled     = codeError("throttled")
	errLockedEdit    = codeError("locked_edit")
	errNeedsEnd      = codeError("needs_end")
	errTooMany       = codeError("too_many")
)

type rule struct {
	Kind  string `json:"kind"`
	Value string `json:"value"`
}

type appEntry struct {
	Name  string `json:"name"`
	Rules []rule `json:"rules"`
}

// locks all have to be satisfied to turn a running block off before its end.
type locks struct {
	// Timer: not at all before the end time.
	Timer bool `json:"timer"`
	// Restart: only after the computer was restarted.
	Restart bool `json:"restart"`
	// DelayMinutes: ask first, then wait this long.
	DelayMinutes int `json:"delay_minutes"`
	// RandomText: type this many random characters.
	RandomText int `json:"random_text"`
	// PasswordHash is never sent to the app.
	PasswordHash string `json:"password_hash,omitempty"`
}

func (l locks) any() bool {
	return l.Timer || l.Restart || l.DelayMinutes > 0 || l.RandomText > 0 || l.PasswordHash != ""
}

type activation struct {
	Source      string     `json:"source"`
	Started     time.Time  `json:"started"`
	Until       *time.Time `json:"until,omitempty"`
	CloseAt     time.Time  `json:"close_at"`
	BootID      string     `json:"boot_id"`
	UnlockReady *time.Time `json:"unlock_ready,omitempty"`
	Challenge   string     `json:"challenge,omitempty"`
}

type blockList struct {
	ID     string      `json:"id"`
	Name   string      `json:"name"`
	Sites  []string    `json:"sites"`
	Apps   []appEntry  `json:"apps"`
	Focus  bool        `json:"focus"`
	Locks  locks       `json:"locks"`
	Active *activation `json:"active,omitempty"`

	Failures     int       `json:"failures,omitempty"`
	BlockedUntil time.Time `json:"blocked_until,omitzero"`
}

type state struct {
	Lists []*blockList `json:"lists"`
	// ClockOffset is wall time minus time since boot, in nanoseconds. It only
	// changes when somebody sets the clock.
	ClockOffset int64  `json:"clock_offset"`
	BootID      string `json:"boot_id"`
	// ClockSettled: the clock was confirmed since this boot. Until then a wrong
	// one (another system set it, an empty battery) must not end any block.
	ClockSettled bool `json:"clock_settled"`
}

type event struct {
	Seq  int       `json:"seq"`
	Time time.Time `json:"time"`
	// closing, closed or denied
	Kind string `json:"kind"`
	App  string `json:"app"`
}

// clock is the outside world as far as time goes, replaceable in tests.
type clock interface {
	Now() time.Time
	SinceBoot() time.Duration
	BootID() string
	Synchronized() bool
}

// engine holds the block lists and decides what a request may change.
type engine struct {
	mu      sync.Mutex
	st      state
	clock   clock
	persist func(state) error
	// dirty: the state has changes that are not on disk yet.
	dirty bool

	events  []event
	nextSeq int
	guarded bool
}

func newEngine(st state, c clock, persist func(state) error) *engine {
	e := &engine{
		st:      st,
		clock:   c,
		persist: persist,
		nextSeq: 1,
	}
	if e.st.BootID != c.BootID() {
		e.st.BootID = c.BootID()
		e.st.ClockOffset = e.offset()
		e.st.ClockSettled = false
		for _, l := range e.st.Lists {
			// A wait has to be sat out in one go, on a clock that can be trusted.
			if l.Active != nil {
				l.Active.UnlockReady = nil
			}
		}
		e.dirty = true
	}
	return e
}

func (e *engine) offset() int64 {
	return e.clock.Now().UnixNano() - int64(e.clock.SinceBoot())
}

// settle brings the state up to the current time: it undoes clock changes and
// ends blocks that ran out. Every entry point calls it first.
func (e *engine) settle() time.Time {
	now := e.clock.Now()
	settling := !e.st.ClockSettled && (e.clock.Synchronized() || e.clock.SinceBoot() > clockPatience)
	// Setting the clock forward must not end a block early, so deadlines move with it.
	if jump := time.Duration(e.offset() - e.st.ClockOffset); jump > clockTolerance || jump < -clockTolerance {
		e.st.ClockOffset += int64(jump)
		for _, l := range e.st.Lists {
			// The first correction after a boot repairs the clock. Only what was
			// started on the wrong clock moves along; older ends were right.
			if !e.st.ClockSettled && (l.Active == nil || l.Active.BootID != e.st.BootID) {
				continue
			}
			if !l.BlockedUntil.IsZero() {
				l.BlockedUntil = l.BlockedUntil.Add(jump)
			}
			a := l.Active
			if a == nil {
				continue
			}
			a.Started = a.Started.Add(jump)
			a.CloseAt = a.CloseAt.Add(jump)
			if a.Until != nil {
				a.Until = new(a.Until.Add(jump))
			}
			if a.UnlockReady != nil {
				a.UnlockReady = new(a.UnlockReady.Add(jump))
			}
		}
		e.dirty = true
	}
	if settling {
		e.st.ClockSettled = true
		e.dirty = true
	}
	if !e.st.ClockSettled {
		return now
	}
	for _, l := range e.st.Lists {
		a := l.Active
		if a == nil {
			continue
		}
		if a.Until != nil && !now.Before(*a.Until) {
			l.Active = nil
			e.dirty = true
		} else if a.UnlockReady != nil && now.After(a.UnlockReady.Add(unlockWindow)) {
			a.UnlockReady = nil
			e.dirty = true
		}
	}
	return now
}

func (e *engine) flush() error {
	if !e.dirty {
		return nil
	}
	if err := e.persist(e.st); err != nil {
		return fmt.Errorf("saving the state: %w", err)
	}
	e.dirty = false
	return nil
}

func (e *engine) find(id string) *blockList {
	for _, l := range e.st.Lists {
		if l.ID == id {
			return l
		}
	}
	return nil
}

// change runs fn on the settled state and saves the outcome, also when fn
// fails: a wrong password has to be remembered.
func (e *engine) change(fn func(now time.Time) error) error {
	e.mu.Lock()
	defer e.mu.Unlock()
	err := fn(e.settle())
	e.dirty = true
	// Not joined when saving worked: the app knows the plain error codes.
	if saveErr := e.flush(); saveErr != nil {
		return errors.Join(err, saveErr)
	}
	return err
}

// ─── Editing ─────────────────────────────────────────────────────────

type listInput struct {
	ID    string     `json:"id"`
	Name  string     `json:"name"`
	Sites []string   `json:"sites"`
	Apps  []appEntry `json:"apps"`
	Focus bool       `json:"focus"`
	Locks struct {
		Timer        bool `json:"timer"`
		Restart      bool `json:"restart"`
		DelayMinutes int  `json:"delay_minutes"`
		RandomText   int  `json:"random_text"`
		// Password sets a new one; HasPassword without it keeps the current one.
		HasPassword bool   `json:"has_password"`
		Password    string `json:"password"`
	} `json:"locks"`
}

func (e *engine) save(in listInput) (string, error) {
	next, err := in.validate()
	if err != nil {
		return "", err
	}
	id := in.ID
	return id, e.change(func(time.Time) error {
		var current *blockList
		if in.ID != "" {
			if current = e.find(in.ID); current == nil {
				return errNotFound
			}
		}
		if in.Locks.HasPassword && in.Locks.Password == "" {
			if current == nil || current.Locks.PasswordHash == "" {
				return errors.New("a password is required")
			}
			next.Locks.PasswordHash = current.Locks.PasswordHash
		}
		sites, apps := len(next.Sites), len(next.Apps)
		for _, l := range e.st.Lists {
			if l != current {
				sites += len(l.Sites)
				apps += len(l.Apps)
			}
		}
		if sites > maxSites || apps > maxApps {
			return errTooMany
		}
		if current == nil {
			if len(e.st.Lists) >= maxLists {
				return errTooMany
			}
			next.ID = randomID()
			id = next.ID
			e.st.Lists = append(e.st.Lists, next)
			return nil
		}
		// A running, locked block may only get stricter.
		if current.Active != nil && current.Locks.any() && !current.onlyExtendedBy(next) {
			return errLockedEdit
		}
		if err := current.relock(next.Locks, e.clock.BootID()); err != nil {
			return err
		}
		current.Name = next.Name
		current.Sites = next.Sites
		current.Apps = next.Apps
		current.Focus = next.Focus
		current.Locks = next.Locks
		return nil
	})
}

// relock prepares a running block for new locks, so that each can be opened again.
func (l *blockList) relock(next locks, bootID string) error {
	a := l.Active
	if a == nil {
		return nil
	}
	if next.Timer && a.Until == nil {
		return errNeedsEnd
	}
	if next.Restart && !l.Locks.Restart {
		a.BootID = bootID
	}
	if next.RandomText != l.Locks.RandomText {
		a.Challenge = randomText(next.RandomText)
	}
	return nil
}

func (l *blockList) onlyExtendedBy(next *blockList) bool {
	if l.Locks != next.Locks || l.Focus != next.Focus {
		return false
	}
	for _, site := range l.Sites {
		if !slices.Contains(next.Sites, site) {
			return false
		}
	}
	rules := map[rule]bool{}
	for _, a := range next.Apps {
		for _, r := range a.Rules {
			rules[r] = true
		}
	}
	for _, a := range l.Apps {
		for _, r := range a.Rules {
			if !rules[r] {
				return false
			}
		}
	}
	return true
}

func (in listInput) validate() (*blockList, error) {
	out := &blockList{
		Name:  strings.TrimSpace(in.Name),
		Sites: []string{},
		Apps:  []appEntry{},
		Focus: in.Focus,
		Locks: locks{
			Timer:        in.Locks.Timer,
			Restart:      in.Locks.Restart,
			DelayMinutes: in.Locks.DelayMinutes,
			RandomText:   in.Locks.RandomText,
		},
	}
	if out.Name == "" || len(out.Name) > 200 || !printable(out.Name) {
		return nil, errors.New("invalid name")
	}
	if len(in.Sites) > maxSites || len(in.Apps) > maxApps {
		return nil, errTooMany
	}
	for _, raw := range in.Sites {
		site, err := normalizeSite(raw)
		if err != nil {
			return nil, err
		}
		if !slices.Contains(out.Sites, site) {
			out.Sites = append(out.Sites, site)
		}
	}
	for _, a := range in.Apps {
		a.Name = strings.TrimSpace(a.Name)
		if a.Name == "" || len(a.Name) > 200 || !printable(a.Name) || len(a.Rules) == 0 || len(a.Rules) > maxRules {
			return nil, errors.New("invalid app")
		}
		for _, r := range a.Rules {
			if err := r.validate(); err != nil {
				return nil, err
			}
			if err := r.checkTarget(); err != nil {
				return nil, err
			}
		}
		out.Apps = append(out.Apps, a)
	}
	if d := in.Locks.DelayMinutes; d < 0 || d > maxDelayMinutes {
		return nil, errors.New("invalid wait")
	}
	if n := in.Locks.RandomText; n < 0 || n > maxRandomText {
		return nil, errors.New("invalid text length")
	}
	if in.Locks.HasPassword && in.Locks.Password != "" {
		hash, err := hashPassword(in.Locks.Password)
		if err != nil {
			return nil, err
		}
		out.Locks.PasswordHash = hash
	}
	return out, nil
}

func printable(s string) bool {
	return !strings.ContainsFunc(s, func(r rune) bool { return r < 0x20 || r == 0x7f })
}

func (e *engine) remove(id string) error {
	return e.change(func(time.Time) error {
		l := e.find(id)
		if l == nil {
			return errNotFound
		}
		if l.Active != nil && l.Locks.any() {
			return errLockedEdit
		}
		e.st.Lists = slices.DeleteFunc(e.st.Lists, func(x *blockList) bool { return x == l })
		return nil
	})
}

// ─── Turning blocks on and off ───────────────────────────────────────

func (e *engine) activate(l *blockList, source string, now time.Time, until *time.Time) error {
	if a := l.Active; a != nil {
		// Already running: it can get longer, or endless, but never shorter.
		if source == sourceManual {
			a.Source = sourceManual
		}
		switch {
		case a.Until == nil:
		case until == nil:
			if l.Locks.Timer {
				return errNeedsEnd
			}
			a.Until = nil
		case until.After(*a.Until):
			a.Until = until
		}
		return nil
	}
	if until == nil && l.Locks.Timer {
		return errNeedsEnd
	}
	l.Active = &activation{
		Source:  source,
		Started: now,
		Until:   until,
		CloseAt: now.Add(closeGrace),
		BootID:  e.clock.BootID(),
	}
	if l.Locks.RandomText > 0 {
		l.Active.Challenge = randomText(l.Locks.RandomText)
	}
	return nil
}

// on starts a block for some minutes, or until it is turned off (0).
func (e *engine) on(id string, minutes int) error {
	if minutes < 0 || minutes > maxMinutes {
		return errors.New("invalid duration")
	}
	return e.change(func(now time.Time) error {
		l := e.find(id)
		if l == nil {
			return errNotFound
		}
		var until *time.Time
		if minutes > 0 {
			until = new(now.Add(time.Duration(minutes) * time.Minute))
		}
		return e.activate(l, sourceManual, now, until)
	})
}

func (e *engine) off(id, password, text string) error {
	return e.change(func(now time.Time) error {
		l := e.find(id)
		if l == nil {
			return errNotFound
		}
		if l.Active == nil {
			return nil
		}
		if err := l.unlock(now, e.clock.BootID(), password, text); err != nil {
			return err
		}
		l.Active = nil
		return nil
	})
}

func (l *blockList) unlock(now time.Time, bootID, password, text string) error {
	a := l.Active
	if l.Locks.Timer {
		return errLockedTimer
	}
	if l.Locks.Restart && a.BootID == bootID {
		return errLockedRestart
	}
	if l.Locks.DelayMinutes > 0 && (a.UnlockReady == nil || now.Before(*a.UnlockReady)) {
		return errLockedDelay
	}
	if l.Locks.RandomText > 0 && (a.Challenge == "" || subtle.ConstantTimeCompare([]byte(text), []byte(a.Challenge)) != 1) {
		return errWrongText
	}
	if l.Locks.PasswordHash != "" {
		if now.Before(l.BlockedUntil) {
			return errThrottled
		}
		if !checkPassword(l.Locks.PasswordHash, password) {
			l.Failures++
			if over := l.Failures - freeAttempts; over >= 0 {
				l.BlockedUntil = now.Add(min(30*time.Second<<min(over, 6), 15*time.Minute))
			}
			return errWrongPassword
		}
		l.Failures = 0
		l.BlockedUntil = time.Time{}
	}
	return nil
}

// requestUnlock starts the wait of the delay lock.
func (e *engine) requestUnlock(id string) error {
	return e.change(func(now time.Time) error {
		l := e.find(id)
		if l == nil || l.Active == nil {
			return errNotFound
		}
		if l.Locks.DelayMinutes > 0 && l.Active.UnlockReady == nil {
			l.Active.UnlockReady = new(now.Add(time.Duration(l.Locks.DelayMinutes) * time.Minute))
		}
		return nil
	})
}

// focusStart turns on every list linked to the focus timer until the given time.
func (e *engine) focusStart(until time.Time) error {
	return e.change(func(now time.Time) error {
		if !until.After(now) || until.After(now.Add(maxFocusMinutes*time.Minute)) {
			return errors.New("invalid end")
		}
		for _, l := range e.st.Lists {
			if !l.Focus || (l.Active != nil && l.Active.Source != sourceFocus) {
				continue
			}
			if l.Active != nil && !l.Locks.any() {
				// Unlocked blocks simply follow the timer, also when it gets shorter.
				l.Active.Until = &until
				continue
			}
			if err := e.activate(l, sourceFocus, now, &until); err != nil {
				return err
			}
		}
		return nil
	})
}

// focusStop ends what focusStart began. Locked lists run on to their end:
// otherwise stopping the timer would open every lock.
func (e *engine) focusStop() error {
	return e.change(func(time.Time) error {
		for _, l := range e.st.Lists {
			if l.Active != nil && l.Active.Source == sourceFocus && !l.Locks.any() {
				l.Active = nil
			}
		}
		return nil
	})
}

// ─── Reading ─────────────────────────────────────────────────────────

type locksView struct {
	Timer        bool `json:"timer"`
	Restart      bool `json:"restart"`
	DelayMinutes int  `json:"delay_minutes"`
	RandomText   int  `json:"random_text"`
	HasPassword  bool `json:"has_password"`
}

type activeView struct {
	Source      string     `json:"source"`
	Started     time.Time  `json:"started"`
	Until       *time.Time `json:"until"`
	UnlockReady *time.Time `json:"unlock_ready"`
	Restarted   bool       `json:"restarted"`
	Challenge   string     `json:"challenge,omitempty"`
	RetryAt     *time.Time `json:"retry_at"`
}

type listView struct {
	ID     string      `json:"id"`
	Name   string      `json:"name"`
	Sites  []string    `json:"sites"`
	Apps   []appEntry  `json:"apps"`
	Focus  bool        `json:"focus"`
	Locks  locksView   `json:"locks"`
	Active *activeView `json:"active"`
}

type statusView struct {
	Version int        `json:"version"`
	Now     time.Time  `json:"now"`
	Lists   []listView `json:"lists"`
	Events  []event    `json:"events"`
	// Guarded: launches are refused outright, not just closed again.
	Guarded bool `json:"guarded"`
}

func (e *engine) status() statusView {
	e.mu.Lock()
	defer e.mu.Unlock()
	now := e.settle()
	out := statusView{
		Version: Version,
		Now:     now,
		Lists:   []listView{},
		Events:  append([]event{}, e.events...),
		Guarded: e.guarded,
	}
	for _, l := range e.st.Lists {
		v := listView{
			ID:    l.ID,
			Name:  l.Name,
			Sites: l.Sites,
			Apps:  l.Apps,
			Focus: l.Focus,
			Locks: locksView{
				Timer:        l.Locks.Timer,
				Restart:      l.Locks.Restart,
				DelayMinutes: l.Locks.DelayMinutes,
				RandomText:   l.Locks.RandomText,
				HasPassword:  l.Locks.PasswordHash != "",
			},
		}
		if a := l.Active; a != nil {
			v.Active = &activeView{
				Source:      a.Source,
				Started:     a.Started,
				Until:       a.Until,
				UnlockReady: a.UnlockReady,
				Restarted:   a.BootID != e.clock.BootID(),
				Challenge:   a.Challenge,
			}
			if now.Before(l.BlockedUntil) {
				v.Active.RetryAt = new(l.BlockedUntil)
			}
		}
		out.Lists = append(out.Lists, v)
	}
	return out
}

// target is an app to block now. Running copies are closed from CloseAt on.
type target struct {
	Name    string
	Rules   []rule
	CloseAt time.Time
}

type enforcement struct {
	Now   time.Time
	Sites []string
	Apps  []target
}

// current returns what has to be blocked right now.
func (e *engine) current() (enforcement, error) {
	e.mu.Lock()
	defer e.mu.Unlock()
	now := e.settle()
	err := e.flush()
	out := enforcement{Now: now}
	for _, l := range e.st.Lists {
		if l.Active == nil {
			continue
		}
		out.Sites = append(out.Sites, l.Sites...)
		for _, a := range l.Apps {
			out.Apps = append(out.Apps, target{
				Name:    a.Name,
				Rules:   slices.Clone(a.Rules),
				CloseAt: l.Active.CloseAt,
			})
		}
	}
	slices.Sort(out.Sites)
	out.Sites = slices.Compact(out.Sites)
	return out, err
}

func (e *engine) report(kind, app string) {
	e.mu.Lock()
	defer e.mu.Unlock()
	now := e.clock.Now()
	// Programs often retry a refused launch several times in a row.
	for _, old := range e.events {
		if old.Kind == kind && old.App == app && now.Sub(old.Time) < 3*time.Second {
			return
		}
	}
	e.events = append(e.events, event{
		Seq:  e.nextSeq,
		Time: now,
		Kind: kind,
		App:  app,
	})
	e.nextSeq++
	if len(e.events) > maxEvents {
		e.events = e.events[len(e.events)-maxEvents:]
	}
}

func (e *engine) setGuarded(on bool) {
	e.mu.Lock()
	defer e.mu.Unlock()
	e.guarded = on
}

// ─── Secrets ─────────────────────────────────────────────────────────

func randomID() string {
	b := make([]byte, 8)
	rand.Read(b)
	return hex.EncodeToString(b)
}

// randomText leaves out characters that look alike.
func randomText(n int) string {
	const alphabet = "abcdefghjkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789"
	out := make([]byte, n)
	for i := range out {
		k, err := rand.Int(rand.Reader, big.NewInt(int64(len(alphabet))))
		if err != nil {
			panic(err)
		}
		out[i] = alphabet[k.Int64()]
	}
	return string(out)
}

func hashPassword(password string) (string, error) {
	if len(password) < 4 || len(password) > 256 {
		return "", errors.New("the password must have 4 to 256 characters")
	}
	salt := make([]byte, 16)
	rand.Read(salt)
	key, err := pbkdf2.Key(sha256.New, password, salt, pbkdf2Rounds, 32)
	if err != nil {
		return "", err
	}
	enc := base64.RawStdEncoding.EncodeToString
	return strings.Join([]string{"pbkdf2-sha256", strconv.Itoa(pbkdf2Rounds), enc(salt), enc(key)}, "$"), nil
}

func checkPassword(hash, password string) bool {
	parts := strings.Split(hash, "$")
	if len(parts) != 4 || len(password) > 256 {
		return false
	}
	rounds, err1 := strconv.Atoi(parts[1])
	salt, err2 := base64.RawStdEncoding.DecodeString(parts[2])
	want, err3 := base64.RawStdEncoding.DecodeString(parts[3])
	if errors.Join(err1, err2, err3) != nil || len(want) == 0 {
		return false
	}
	got, err := pbkdf2.Key(sha256.New, password, salt, rounds, len(want))
	return err == nil && subtle.ConstantTimeCompare(got, want) == 1
}
