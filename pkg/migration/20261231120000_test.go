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
	"time"

	"code.vikunja.io/api/pkg/db"

	"github.com/stretchr/testify/require"
)

func TestAddMainAgentChat20261231120000(t *testing.T) {
	x, err := db.CreateTestEngine()
	require.NoError(t, err)

	table := agentChats20261225120000{}
	t.Cleanup(func() {
		require.NoError(t, x.DropTables(table))
	})
	require.NoError(t, x.DropTables(table))
	require.NoError(t, x.Sync2(table))
	day := func(d int) time.Time { return time.Date(2026, 12, d, 12, 0, 0, 0, time.UTC) }
	for _, chat := range []*agentChats20261225120000{
		{ID: 1, UserID: 1, SessionID: "a", RunID: "r1", Title: "Older", Updated: day(1)},
		{ID: 2, UserID: 1, SessionID: "b", RunID: "r2", Title: "Latest", Updated: day(3)},
		{ID: 3, UserID: 1, SessionID: "c", Title: "Never answered", Updated: day(4)},
		{ID: 4, UserID: 2, SessionID: "d", RunID: "r4", Title: "Someone else", Updated: day(2)},
	} {
		_, err := x.NoAutoTime().Insert(chat)
		require.NoError(t, err)
	}
	before := table20261225120000(t, x, "agent_chats")
	require.NotEmpty(t, before.Indexes)

	require.NoError(t, addMainAgentChat20261231120000(x))

	after := table20261225120000(t, x, "agent_chats")
	for _, column := range append(before.ColumnsSeq(), "main") {
		require.NotNilf(t, after.GetColumn(column), "column %s is missing", column)
	}
	for index := range before.Indexes {
		require.Containsf(t, after.Indexes, index, "migration dropped index %s", index)
	}
	ids := []int64{}
	require.NoError(t, x.Table("agent_chats").Where("main = ?", true).OrderBy("id").Cols("id").Find(&ids))
	require.Equal(t, []int64{2, 4}, ids)
}
