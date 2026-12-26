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
	"net"
	"net/http"
	"net/url"
	"strings"
	"time"

	"code.vikunja.io/api/pkg/utils"
	"code.vikunja.io/api/pkg/version"

	"code.dny.dev/ssrf"
)

// maxFeedSize caps how much of a feed is read; larger calendars are rejected.
const maxFeedSize = 10 << 20

// retryWait is how long Download waits before trying a failed connection
// again. A var for tests.
var retryWait = 2 * time.Second

// ErrInvalidURL is returned for URLs that are not http(s) or webcal(s).
var ErrInvalidURL = errors.New("the calendar url must be an http, https or webcal url")

// FetchError describes why a feed could not be loaded.
type FetchError struct {
	Reason string
	// network is set when the calendar server could not be reached at all,
	// which is often only a hiccup worth trying again.
	network bool
}

func (e *FetchError) Error() string { return e.Reason }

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

// Download loads and parses the feed at rawURL, returning the parsed feed and
// its raw data. Requests go through the SSRF-guarded client, so feeds on
// private networks are only reachable when the admin allows it. When the
// calendar server can't be reached, it is tried once more after a moment.
// Errors are a *FetchError, or ErrInvalidURL.
func Download(ctx context.Context, rawURL string) (*Feed, []byte, error) {
	feedURL, err := NormalizeURL(rawURL)
	if err != nil {
		return nil, nil, err
	}
	feed, data, err := download(ctx, feedURL)
	var fe *FetchError
	if errors.As(err, &fe) && fe.network {
		select {
		case <-ctx.Done():
			return nil, nil, err
		case <-time.After(retryWait):
		}
		feed, data, err = download(ctx, feedURL)
	}
	return feed, data, err
}

func download(ctx context.Context, feedURL string) (*Feed, []byte, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, feedURL, nil)
	if err != nil {
		return nil, nil, &FetchError{Reason: "invalid calendar url"}
	}
	req.Header.Set("Accept", "text/calendar, */*;q=0.5")
	req.Header.Set("User-Agent", "Vikunja/"+version.Version)

	res, err := utils.NewSSRFSafeHTTPClient().Do(req)
	if err != nil {
		return nil, nil, &FetchError{Reason: fmt.Sprintf("could not reach the calendar server: %s", describeRequestError(err)), network: true}
	}
	defer res.Body.Close()

	if res.StatusCode < 200 || res.StatusCode > 299 {
		// The calendar server's own trouble (5xx) may well pass in a moment.
		return nil, nil, &FetchError{network: res.StatusCode >= 500, Reason: fmt.Sprintf("the calendar server responded with %s", res.Status)}
	}

	data, err := io.ReadAll(io.LimitReader(res.Body, maxFeedSize+1))
	if err != nil {
		return nil, nil, &FetchError{Reason: "could not read the calendar", network: true}
	}
	if len(data) > maxFeedSize {
		return nil, nil, &FetchError{Reason: fmt.Sprintf("the calendar is larger than %d MB", maxFeedSize>>20)}
	}

	feed, err := Parse(data)
	if err != nil {
		if errors.Is(err, ErrNotACalendar) {
			return nil, nil, &FetchError{Reason: "the url does not point to an iCalendar (.ics) feed"}
		}
		return nil, nil, &FetchError{Reason: "the calendar could not be parsed"}
	}
	return feed, data, nil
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
	// These two would name addresses of the server's own network.
	if errors.Is(err, ssrf.ErrProhibitedIP) {
		return "its address is on a private network"
	}
	var dnsErr *net.DNSError
	if errors.As(err, &dnsErr) {
		return "its name could not be resolved"
	}
	return err.Error()
}
