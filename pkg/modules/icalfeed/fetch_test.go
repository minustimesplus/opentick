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
	"net/http"
	"net/http/httptest"
	"sync/atomic"
	"testing"
	"time"

	"code.vikunja.io/api/pkg/config"

	"github.com/stretchr/testify/assert"
	"github.com/stretchr/testify/require"
)

func TestFetch(t *testing.T) {
	var hits atomic.Int32
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		hits.Add(1)
		switch r.URL.Path {
		case "/cal.ics":
			w.Header().Set("Content-Type", "text/calendar")
			_, _ = w.Write(calendar(`UID:a
DTSTART:20261016T090000Z`))
		case "/html":
			_, _ = w.Write([]byte("<html></html>"))
		default:
			http.NotFound(w, r)
		}
	}))
	defer srv.Close()

	t.Run("blocks private addresses by default", func(t *testing.T) {
		config.OutgoingRequestsAllowNonRoutableIPs.Set(false)
		_, err := Fetch(context.Background(), srv.URL+"/blocked.ics")
		var fe *FetchError
		require.ErrorAs(t, err, &fe)
		assert.Equal(t, int32(0), hits.Load())
	})

	config.OutgoingRequestsAllowNonRoutableIPs.Set(true)
	defer config.OutgoingRequestsAllowNonRoutableIPs.Set(false)

	t.Run("fetches, parses and caches", func(t *testing.T) {
		before := hits.Load()
		r, err := Fetch(context.Background(), srv.URL+"/cal.ics")
		require.NoError(t, err)
		assert.Equal(t, "Work", r.Feed.Name)
		assert.False(t, r.Stale)
		_, err = Fetch(context.Background(), srv.URL+"/cal.ics")
		require.NoError(t, err)
		assert.Equal(t, before+1, hits.Load())

		Invalidate(srv.URL + "/cal.ics")
		_, err = Fetch(context.Background(), srv.URL+"/cal.ics")
		require.NoError(t, err)
		assert.Equal(t, before+2, hits.Load())
	})

	t.Run("http error", func(t *testing.T) {
		_, err := Fetch(context.Background(), srv.URL+"/missing.ics")
		var fe *FetchError
		require.ErrorAs(t, err, &fe)
		assert.Contains(t, fe.Reason, "404")
	})

	t.Run("not a calendar", func(t *testing.T) {
		_, err := Fetch(context.Background(), srv.URL+"/html")
		var fe *FetchError
		require.ErrorAs(t, err, &fe)
		assert.Contains(t, fe.Reason, "iCalendar")
	})

	t.Run("invalid url", func(t *testing.T) {
		_, err := Fetch(context.Background(), "ftp://example.com/a.ics")
		require.ErrorIs(t, err, ErrInvalidURL)
	})
}

func TestFetchFallback(t *testing.T) {
	config.OutgoingRequestsAllowNonRoutableIPs.Set(true)
	defer config.OutgoingRequestsAllowNonRoutableIPs.Set(false)

	var failing atomic.Bool
	release := make(chan struct{})
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/slow.ics" {
			<-release
		}
		if failing.Load() {
			http.Error(w, "down", http.StatusServiceUnavailable)
			return
		}
		_, _ = w.Write(calendar(`UID:a
DTSTART:20261016T090000Z`))
	}))
	defer srv.Close()
	defer close(release)

	t.Run("serves the last good copy when refreshing fails", func(t *testing.T) {
		url := srv.URL + "/flaky.ics"
		first, err := Fetch(context.Background(), url)
		require.NoError(t, err)

		failing.Store(true)
		defer failing.Store(false)
		Invalidate(url)
		r, err := Fetch(context.Background(), url)
		require.NoError(t, err)
		assert.True(t, r.Stale)
		assert.Equal(t, first.FetchedAt, r.FetchedAt)
		var fe *FetchError
		require.ErrorAs(t, r.Err, &fe)
		assert.Contains(t, fe.Reason, "503")
	})

	t.Run("fails without an earlier copy", func(t *testing.T) {
		failing.Store(true)
		defer failing.Store(false)
		_, err := Fetch(context.Background(), srv.URL+"/never.ics")
		var fe *FetchError
		require.ErrorAs(t, err, &fe)
	})

	t.Run("stops waiting for a slow feed and keeps downloading", func(t *testing.T) {
		old := maxWait
		maxWait = 50 * time.Millisecond
		defer func() { maxWait = old }()

		url := srv.URL + "/slow.ics"
		_, err := Fetch(context.Background(), url)
		require.ErrorIs(t, err, errSlow)

		release <- struct{}{}
		require.Eventually(t, func() bool {
			r, err := Fetch(context.Background(), url)
			return err == nil && !r.Stale
		}, 2*time.Second, 10*time.Millisecond)
	})
}
