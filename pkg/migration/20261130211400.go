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

package migration

import (
	"time"

	"src.techknowlogick.com/xormigrate"
	"xorm.io/xorm"
)

type calendarFeeds20261130211400 struct {
	ID        int64     `xorm:"bigint autoincr not null unique pk"`
	URLHash   string    `xorm:"varchar(64) not null unique 'url_hash'"`
	URL       string    `xorm:"text not null 'url'"`
	Data      string    `xorm:"longtext null"`
	FetchedAt time.Time `xorm:"datetime null"`
	CheckedAt time.Time `xorm:"datetime null"`
	LastError string    `xorm:"text null"`
	Failures  int       `xorm:"int not null default 0"`
	NextCheck time.Time `xorm:"datetime null index"`
}

func (calendarFeeds20261130211400) TableName() string {
	return "calendar_feeds"
}

func addCalendarFeeds20261130211400(tx *xorm.Engine) error {
	return tx.Sync(calendarFeeds20261130211400{}) //nolint:forbidigo // brand-new table, nothing to drop
}

func dropCalendarFeeds20261130211400(tx *xorm.Engine) error {
	return tx.DropTables(calendarFeeds20261130211400{})
}

func init() {
	migrations = append(migrations, &xormigrate.Migration{
		ID:          "20261130211400",
		Description: "Add the server's copies of subscribed calendar feeds",
		Migrate:     addCalendarFeeds20261130211400,
		Rollback:    dropCalendarFeeds20261130211400,
	})
}
