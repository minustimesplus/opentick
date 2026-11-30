// Vikunja is a to-do list application to facilitate your life.
// Copyright 2018-present Vikunja and contributors. All rights reserved.
//
// This program is free software: you can redistribute it and/or modify
// it under the terms of the GNU Affero General Public License as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
// GNU Affero General Public License for more details.
//
// You should have received a copy of the GNU Affero General Public License
// along with this program.  If not, see <https://www.gnu.org/licenses/>.

package icalfeed

import (
	"context"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"time"

	"code.vikunja.io/api/pkg/utils"
	"code.vikunja.io/api/pkg/version"

	"golang.org/x/sync/singleflight"
)

const (
	// maxFeedSize caps how much of a feed is read; larger calendars are rejected.
	maxFeedSize = 10 << 20
	cacheTTL    = 15 * time.Minute
	// Failures are cached briefly so a broken feed is not hammered on every
	// calendar navigation, but a fixed one recovers quickly.
	errorCacheTTL = time.Minute
	// staleTTL is how long the last good copy of a feed is kept to fall back
	// on while refreshing it fails.
	staleTTL        = 7 * 24 * time.Hour
	maxCacheEntries = 512
)

// maxWait is how long a request waits for a feed download. The download goes
// on in the background and a later request gets its result. It stays well
// below the 15 seconds the desktop app's proxy waits for an answer, so a slow
// feed never makes the app think the server is down. A var for tests.
var maxWait = 10 * time.Second

// ErrInvalidURL is returned for URLs that are not http(s) or webcal(s).
var ErrInvalidURL = errors.New("the calendar url must be an http, https or webcal url")

// FetchError describes why a feed could not be loaded.
type FetchError struct {
	Reason string
}

func (e *FetchError) Error() string { return e.Reason }

// errSlow is returned (or reported as the stale reason) when a download takes
// longer than maxWait. It keeps running, so asking again shortly will succeed.
var errSlow = &FetchError{Reason: "the calendar server is taking long to respond, trying again shortly"}

// NormalizeURL validates a subscription URL and rewrites webcal(s):// to https://.
func NormalizeURL(raw string) (string, error) {
	u, err := url.Parse(strings.TrimSpace(raw))
	if err != nil || u.Host == "" {
		return "", ErrInvalidURL
	}
	switch strings.ToLower(u.Scheme) {
	case "http", "https":
		u.Scheme = strings.ToLower(u.Scheme)
	case "webcal", "webcals":
		u.Scheme = "https"
	default:
		return "", ErrInvalidURL
	}
	return u.String(), nil
}

// Result is a loaded feed.
type Result struct {
	Feed *Feed
	// FetchedAt is when Feed was downloaded.
	FetchedAt time.Time
	// Stale is set when Feed is the last good copy, served because the feed
	// could not be refreshed. Err says why.
	Stale bool
	Err   error
}

type cacheEntry struct {
	// feed is the last good copy, nil if the feed never loaded.
	feed      *Feed
	fetchedAt time.Time
	// err is why the last download failed; nil when feed is current.
	err     error
	expires time.Time
}

func (e cacheEntry) result() (*Result, error) {
	if e.feed == nil {
		return nil, e.err
	}
	return &Result{Feed: e.feed, FetchedAt: e.fetchedAt, Stale: e.err != nil, Err: e.err}, nil
}

var (
	cacheMu sync.Mutex
	cache   = map[string]*cacheEntry{}
	flight  singleflight.Group
)

func lookup(feedURL string) (cacheEntry, bool) {
	cacheMu.Lock()
	defer cacheMu.Unlock()
	e, ok := cache[feedURL]
	if !ok {
		return cacheEntry{}, false
	}
	return *e, true
}

// Fetch loads and parses the feed at rawURL, serving it from an in-memory
// cache for a few minutes. Requests go through the SSRF-guarded client, so
// feeds on private networks are only reachable when the admin allows it.
//
// When the feed can't be refreshed (the server fails, or answers slower than
// maxWait), the last good copy is returned marked stale, if there is one.
func Fetch(ctx context.Context, rawURL string) (*Result, error) {
	feedURL, err := NormalizeURL(rawURL)
	if err != nil {
		return nil, err
	}

	if e, ok := lookup(feedURL); ok && time.Now().Before(e.expires) {
		return e.result()
	}

	ch := flight.DoChan(feedURL, func() (any, error) {
		// Detached from the caller so one aborted (or impatient) request does
		// not fail the other callers sharing this fetch, and a slow download
		// still lands in the cache for the next request.
		feed, err := download(context.WithoutCancel(ctx), feedURL)
		return store(feedURL, feed, err), nil
	})

	timer := time.NewTimer(maxWait)
	defer timer.Stop()
	select {
	case r := <-ch:
		return r.Val.(cacheEntry).result()
	case <-timer.C:
		if e, ok := lookup(feedURL); ok && e.feed != nil {
			return &Result{Feed: e.feed, FetchedAt: e.fetchedAt, Stale: true, Err: errSlow}, nil
		}
		return nil, errSlow
	case <-ctx.Done():
		return nil, ctx.Err()
	}
}

// Invalidate makes the next Fetch reload a feed. Its last good copy stays as
// a fallback in case that fails.
func Invalidate(rawURL string) {
	feedURL, err := NormalizeURL(rawURL)
	if err != nil {
		return
	}
	cacheMu.Lock()
	if e, ok := cache[feedURL]; ok {
		e.expires = time.Time{}
	}
	cacheMu.Unlock()
}

func store(feedURL string, feed *Feed, err error) cacheEntry {
	now := time.Now()

	cacheMu.Lock()
	defer cacheMu.Unlock()

	e := cacheEntry{feed: feed, fetchedAt: now, expires: now.Add(cacheTTL)}
	if err != nil {
		e = cacheEntry{err: err, expires: now.Add(errorCacheTTL)}
		if prev, ok := cache[feedURL]; ok && prev.feed != nil && now.Sub(prev.fetchedAt) < staleTTL {
			e.feed, e.fetchedAt = prev.feed, prev.fetchedAt
		}
	}

	if _, exists := cache[feedURL]; !exists && len(cache) >= maxCacheEntries {
		for k, old := range cache {
			if now.After(old.expires) && (old.feed == nil || now.Sub(old.fetchedAt) >= staleTTL) {
				delete(cache, k)
			}
		}
		// Still full: drop an arbitrary entry rather than grow unbounded.
		for k := range cache {
			if len(cache) < maxCacheEntries {
				break
			}
			delete(cache, k)
		}
	}
	cache[feedURL] = &e
	return e
}

func download(ctx context.Context, feedURL string) (*Feed, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, feedURL, nil)
	if err != nil {
		return nil, &FetchError{Reason: "invalid calendar url"}
	}
	req.Header.Set("Accept", "text/calendar, */*;q=0.5")
	req.Header.Set("User-Agent", "Vikunja/"+version.Version)

	res, err := utils.NewSSRFSafeHTTPClient().Do(req)
	if err != nil {
		return nil, &FetchError{Reason: fmt.Sprintf("could not reach the calendar server: %s", describeRequestError(err))}
	}
	defer res.Body.Close()

	if res.StatusCode < 200 || res.StatusCode > 299 {
		return nil, &FetchError{Reason: fmt.Sprintf("the calendar server responded with %s", res.Status)}
	}

	data, err := io.ReadAll(io.LimitReader(res.Body, maxFeedSize+1))
	if err != nil {
		return nil, &FetchError{Reason: "could not read the calendar"}
	}
	if len(data) > maxFeedSize {
		return nil, &FetchError{Reason: fmt.Sprintf("the calendar is larger than %d MB", maxFeedSize>>20)}
	}

	feed, err := Parse(data)
	if err != nil {
		if errors.Is(err, ErrNotACalendar) {
			return nil, &FetchError{Reason: "the url does not point to an iCalendar (.ics) feed"}
		}
		return nil, &FetchError{Reason: "the calendar could not be parsed"}
	}
	return feed, nil
}

// describeRequestError strips the URL from transport errors: it may carry a
// secret token and is already known to the caller.
func describeRequestError(err error) string {
	var urlErr *url.Error
	if errors.As(err, &urlErr) {
		err = urlErr.Err
	}
	if errors.Is(err, context.DeadlineExceeded) {
		return "timed out"
	}
	return err.Error()
}
