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

func TestAddAgentMail20261225200000(t *testing.T) {
	x, err := db.CreateTestEngine()
	require.NoError(t, err)

	tables := []any{
		agentConfigsBefore20261225120000{},
		agentChats20261225120000{},
	}
	t.Cleanup(func() {
		require.NoError(t, x.DropTables(tables...))
	})
	require.NoError(t, x.DropTables(tables...))
	require.NoError(t, x.Sync2(tables...))
	_, err = x.Insert(&agentConfigsBefore20261225120000{UserID: 42})
	require.NoError(t, err)

	for name, added := range map[string][]string{
		"agent_configs": {"hermes_watch_mail", "hermes_watched_at"},
		"agent_chats":   {"opening", "unread"},
	} {
		before := table20261225120000(t, x, name)
		require.NotEmpty(t, before.Indexes)
		require.NoError(t, addAgentMail20261225200000(x))
		after := table20261225120000(t, x, name)
		for _, column := range append(before.ColumnsSeq(), added...) {
			require.NotNilf(t, after.GetColumn(column), "column %s is missing", column)
		}
		for index := range before.Indexes {
			require.Containsf(t, after.Indexes, index, "migration dropped index %s", index)
		}
	}

	got := &agentConfigs20261225200000{}
	found, err := x.Where("user_id = ?", 42).Get(got)
	require.NoError(t, err)
	require.True(t, found)
	require.False(t, got.HermesWatchMail)
}
