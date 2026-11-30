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

package models

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"sync"
	"sync/atomic"
	"time"

	"code.vikunja.io/api/pkg/cron"
	"code.vikunja.io/api/pkg/db"
	"code.vikunja.io/api/pkg/log"
	"code.vikunja.io/api/pkg/modules/icalfeed"

	"golang.org/x/sync/singleflight"
	"xorm.io/builder"
)

// CalendarFeed is the server's copy of one subscribed calendar feed, shared by
// every subscription to the same url. A cron job keeps it fresh in the
// background, so showing a calendar never waits on the calendar's server, and
// the copy outlives restarts of the server.
type CalendarFeed struct {
	ID int64 `xorm:"bigint autoincr not null unique pk"`
	// The SHA-256 of the normalized url: urls have no length limit.
	URLHash string `xorm:"varchar(64) not null unique 'url_hash'"`
	URL     string `xorm:"text not null 'url'"`
	// The raw iCalendar data of the last good copy; empty until one loaded.
	Data string `xorm:"longtext null"`
	// When the last good copy was downloaded.
	FetchedAt time.Time `xorm:"datetime null"`
	// When the feed was last tried, successfully or not.
	CheckedAt time.Time `xorm:"datetime null"`
	// Why the last try failed; empty when it worked.
	LastError string `xorm:"text null"`
	// Tries that failed in a row.
	Failures  int       `xorm:"int not null default 0"`
	NextCheck time.Time `xorm:"datetime null index"`
}

// TableName returns the table name for calendar feed copies.
func (*CalendarFeed) TableName() string {
	return "calendar_feeds"
}

const (
	// calendarFeedRefresh is how often a working feed is downloaded again.
	calendarFeedRefresh = 15 * time.Minute
	// calendarFeedMaxBackoff caps the wait between tries of a failing feed.
	calendarFeedMaxBackoff = 30 * time.Minute
	// calendarFeedsPerRun caps how many feeds one cron run refreshes; the rest
	// are due again a minute later.
	calendarFeedsPerRun = 50
	calendarFeedWorkers = 4
	maxParsedFeeds      = 256
)

// calendarFeedWait is how long showing a calendar that has no copy yet waits
// for its first download. The download goes on in the background, so asking
// again shortly gets the result. It stays below the 15 seconds the desktop
// app's proxy waits. A var for tests.
var calendarFeedWait = 10 * time.Second

var errCalendarFeedSlow = &icalfeed.FetchError{Reason: "the calendar server is taking long to respond, trying again shortly"}

// calendarFeedBackoff is how long to wait after the given number of failed tries in a row: 1, 2, 4, … up to 30 minutes.
func calendarFeedBackoff(failures int) time.Duration {
	if failures < 1 {
		return calendarFeedRefresh
	}
	wait := time.Minute
	for i := 1; i < failures && wait < calendarFeedMaxBackoff; i++ {
		wait *= 2
	}
	return min(wait, calendarFeedMaxBackoff)
}

func calendarFeedHash(feedURL string) string {
	sum := sha256.Sum256([]byte(feedURL))
	return hex.EncodeToString(sum[:])
}

type parsedFeed struct {
	feed      *icalfeed.Feed
	fetchedAt time.Time
}

var (
	parsedFeedsMu sync.Mutex
	// Parsed copies by url hash, so a calendar isn't parsed again on every request.
	parsedFeeds = map[string]parsedFeed{}
	feedFlight  singleflight.Group
	// Downloads run in parallel, but their results are saved one at a time:
	// SQLite refuses concurrent writes ("database table is locked").
	saveCalendarFeedMu sync.Mutex
)

func rememberParsedFeed(hash string, feed *icalfeed.Feed, fetchedAt time.Time) {
	parsedFeedsMu.Lock()
	defer parsedFeedsMu.Unlock()
	if _, ok := parsedFeeds[hash]; !ok && len(parsedFeeds) >= maxParsedFeeds {
		// Drop an arbitrary one; it is parsed from the database again if needed.
		for k := range parsedFeeds {
			delete(parsedFeeds, k)
			break
		}
	}
	parsedFeeds[hash] = parsedFeed{feed: feed, fetchedAt: fetchedAt}
}

// getCalendarFeed reads a feed's row without its data.
func getCalendarFeed(hash string) (*CalendarFeed, bool, error) {
	s := db.NewReadSession()
	defer s.Close()
	row := &CalendarFeed{}
	has, err := s.Where("url_hash = ?", hash).Omit("data").Get(row)
	return row, has, err
}

// parsedCalendarFeed returns the parsed last good copy of row.
func parsedCalendarFeed(row *CalendarFeed) (*icalfeed.Feed, error) {
	parsedFeedsMu.Lock()
	hit, ok := parsedFeeds[row.URLHash]
	parsedFeedsMu.Unlock()
	if ok && hit.fetchedAt.Equal(row.FetchedAt) {
		return hit.feed, nil
	}

	s := db.NewReadSession()
	defer s.Close()
	full := &CalendarFeed{}
	if _, err := s.ID(row.ID).Cols("data", "fetched_at").Get(full); err != nil {
		return nil, err
	}
	feed, err := icalfeed.Parse([]byte(full.Data))
	if err != nil {
		return nil, err
	}
	rememberParsedFeed(row.URLHash, feed, full.FetchedAt)
	return feed, nil
}

type feedRefresh struct {
	feed *icalfeed.Feed
	row  *CalendarFeed
}

// refreshCalendarFeed downloads a feed and stores the result, in the
// background. Concurrent refreshes of one feed (the cron job and someone
// opening the calendar) share a single download.
func refreshCalendarFeed(feedURL string) <-chan singleflight.Result {
	hash := calendarFeedHash(feedURL)
	return feedFlight.DoChan(hash, func() (any, error) {
		ctx, cancel := context.WithTimeout(context.Background(), 2*time.Minute)
		defer cancel()
		feed, data, dlErr := icalfeed.Download(ctx, feedURL)
		row, err := saveCalendarFeed(feedURL, hash, data, dlErr)
		if err != nil {
			log.Errorf("Could not save the copy of a calendar feed: %s", err)
		}
		if dlErr != nil {
			return feedRefresh{row: row}, dlErr
		}
		rememberParsedFeed(hash, feed, row.FetchedAt)
		return feedRefresh{feed: feed, row: row}, nil
	})
}

// saveCalendarFeed records the outcome of downloading a feed: the new copy,
// or why it failed and when to try again.
func saveCalendarFeed(feedURL, hash string, data []byte, dlErr error) (*CalendarFeed, error) {
	saveCalendarFeedMu.Lock()
	defer saveCalendarFeedMu.Unlock()
	s := db.NewSession()
	defer s.Close()

	row := &CalendarFeed{}
	has, err := s.Where("url_hash = ?", hash).Omit("data").Get(row)
	if err != nil {
		_ = s.Rollback()
		return row, err
	}
	// Whole seconds, so the time reads back the same from every database.
	now := time.Now().Truncate(time.Second)
	row.URLHash = hash
	row.URL = feedURL
	row.CheckedAt = now
	cols := []string{"url", "checked_at", "last_error", "failures", "next_check"}
	if dlErr == nil {
		row.Data = string(data)
		row.FetchedAt = now
		row.LastError = ""
		row.Failures = 0
		row.NextCheck = now.Add(calendarFeedRefresh)
		cols = append(cols, "data", "fetched_at")
	} else {
		row.LastError = dlErr.Error()
		var fe *icalfeed.FetchError
		if errors.As(dlErr, &fe) {
			row.LastError = fe.Reason
		}
		row.Failures++
		row.NextCheck = now.Add(calendarFeedBackoff(row.Failures))
	}

	if has {
		_, err = s.ID(row.ID).Cols(cols...).Update(row)
	} else {
		_, err = s.Insert(row)
	}
	if err != nil {
		_ = s.Rollback()
		return row, err
	}
	row.Data = ""
	return row, s.Commit()
}

// calendarFeed returns the newest copy of the feed at rawURL and its row, and
// refreshes it in the background when it is due. Only a feed that never
// loaded is downloaded while the caller waits, for up to calendarFeedWait.
func calendarFeed(ctx context.Context, rawURL string) (*icalfeed.Feed, *CalendarFeed, error) {
	feedURL, err := icalfeed.NormalizeURL(rawURL)
	if err != nil {
		return nil, nil, err
	}
	hash := calendarFeedHash(feedURL)
	row, has, err := getCalendarFeed(hash)
	if err != nil {
		return nil, nil, err
	}

	if has && !row.FetchedAt.IsZero() {
		feed, err := parsedCalendarFeed(row)
		if err == nil {
			if !time.Now().Before(row.NextCheck) {
				refreshCalendarFeed(feedURL)
			}
			return feed, row, nil
		}
		log.Errorf("Could not read the stored copy of calendar feed %d, downloading it again: %s", row.ID, err)
	} else if has && time.Now().Before(row.NextCheck) {
		// It never loaded and failed a moment ago: wait for the next try
		// instead of hammering the calendar's server on every request.
		return nil, row, &icalfeed.FetchError{Reason: row.LastError}
	}

	select {
	case r := <-refreshCalendarFeed(feedURL):
		res, _ := r.Val.(feedRefresh)
		if r.Err != nil {
			return nil, res.row, r.Err
		}
		return res.feed, res.row, nil
	case <-time.After(calendarFeedWait):
		return nil, nil, errCalendarFeedSlow
	case <-ctx.Done():
		return nil, nil, ctx.Err()
	}
}

var calendarFeedCronRunning atomic.Bool

// RegisterCalendarFeedRefreshCron registers the cron job that keeps the copies
// of all subscribed calendars fresh and drops those nobody subscribes to anymore.
func RegisterCalendarFeedRefreshCron() {
	err := cron.Schedule("* * * * *", func() {
		// A slow run (many slow feeds) must not overlap with the next one.
		if !calendarFeedCronRunning.CompareAndSwap(false, true) {
			return
		}
		defer calendarFeedCronRunning.Store(false)
		if err := refreshDueCalendarFeeds(time.Now()); err != nil {
			log.Errorf("Could not refresh calendar feeds: %s", err)
		}
	})
	if err != nil {
		log.Errorf("Could not register calendar feed refresh cron: %s", err.Error())
	}
}

// refreshDueCalendarFeeds downloads every subscribed feed that is due (or was
// never loaded), waiting for the downloads to finish.
func refreshDueCalendarFeeds(now time.Time) error {
	s := db.NewSession()
	defer s.Close()

	urls := []string{}
	if err := s.Table("calendar_subscriptions").Distinct("url").Find(&urls); err != nil {
		return err
	}
	rows := []*CalendarFeed{}
	if err := s.Cols("id", "url_hash", "checked_at", "next_check").Find(&rows); err != nil {
		return err
	}
	unused := make(map[string]*CalendarFeed, len(rows))
	for _, r := range rows {
		unused[r.URLHash] = r
	}

	due := []string{}
	for _, u := range urls {
		feedURL, err := icalfeed.NormalizeURL(u)
		if err != nil {
			continue
		}
		hash := calendarFeedHash(feedURL)
		r, ok := unused[hash]
		delete(unused, hash)
		if !ok || !now.Before(r.NextCheck) {
			due = append(due, feedURL)
		}
	}

	// Copies nobody subscribes to anymore. Recent ones may belong to a
	// subscription created since the urls were read.
	stale := []int64{}
	for _, r := range unused {
		if now.Sub(r.CheckedAt) > time.Hour {
			stale = append(stale, r.ID)
		}
	}
	if len(stale) > 0 {
		if _, err := s.In("id", stale).Delete(&CalendarFeed{}); err != nil {
			_ = s.Rollback()
			return err
		}
	}
	if err := s.Commit(); err != nil {
		return err
	}

	if len(due) > calendarFeedsPerRun {
		due = due[:calendarFeedsPerRun]
	}
	sem := make(chan struct{}, calendarFeedWorkers)
	var wg sync.WaitGroup
	for _, feedURL := range due {
		sem <- struct{}{}
		wg.Add(1)
		go func() {
			defer wg.Done()
			<-refreshCalendarFeed(feedURL)
			<-sem
		}()
	}
	wg.Wait()
	return nil
}

// calendarFeedCond selects the feed rows of the given urls.
func calendarFeedCond(urls ...string) builder.Cond {
	hashes := make([]string, 0, len(urls))
	for _, u := range urls {
		if feedURL, err := icalfeed.NormalizeURL(u); err == nil {
			hashes = append(hashes, calendarFeedHash(feedURL))
		}
	}
	return builder.In("url_hash", hashes)
}
