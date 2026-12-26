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
	"testing"

	"code.vikunja.io/api/pkg/db"

	"github.com/stretchr/testify/require"
)

func TestAddContactTasks20261226120000(t *testing.T) {
	x, err := db.CreateTestEngine()
	require.NoError(t, err)

	tables := []any{
		contacts20261114120000{},
		contactTasks20261226120000{},
	}
	t.Cleanup(func() {
		require.NoError(t, x.DropTables(tables...))
	})
	require.NoError(t, x.DropTables(tables...))
	require.NoError(t, x.Sync2(contacts20261114120000{}))
	_, err = x.Insert(&contacts20261114120000{
		UserID:   42,
		FullName: "Ada Lovelace",
	})
	require.NoError(t, err)

	before := table20261225120000(t, x, "contacts")
	require.NotEmpty(t, before.Indexes)
	require.NoError(t, addContactTasks20261226120000(x))
	after := table20261225120000(t, x, "contacts")
	for _, column := range append(before.ColumnsSeq(), "last_contacted", "keep_in_touch_days") {
		require.NotNilf(t, after.GetColumn(column), "column %s is missing", column)
	}
	for index := range before.Indexes {
		require.Containsf(t, after.Indexes, index, "migration dropped index %s", index)
	}

	got := &contacts20261226120000{}
	found, err := x.Where("user_id = ?", 42).Get(got)
	require.NoError(t, err)
	require.True(t, found)
	require.Zero(t, got.KeepInTouchDays)
	require.True(t, got.LastContacted.IsZero())

	_, err = x.Insert(&contactTasks20261226120000{
		ContactID: 1,
		TaskID:    1,
	})
	require.NoError(t, err)
	_, err = x.Insert(&contactTasks20261226120000{
		ContactID: 1,
		TaskID:    1,
	})
	require.Error(t, err, "a task can be linked to a contact once")
}
