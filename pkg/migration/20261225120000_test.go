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
	"xorm.io/xorm"
	"xorm.io/xorm/schemas"
)

type agentConfigsBefore20261225120000 struct {
	ID            int64  `xorm:"bigint autoincr not null unique pk"`
	UserID        int64  `xorm:"bigint not null unique"`
	ClaudeToken   string `xorm:"text null"`
	InboundSecret string `xorm:"varchar(32) null INDEX 'inbound_secret'"`
}

func (agentConfigsBefore20261225120000) TableName() string {
	return "agent_configs"
}

func TestAddHermesChat20261225120000(t *testing.T) {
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
	require.NoError(t, x.Sync2(tables[0]))
	_, err = x.Insert(&agentConfigsBefore20261225120000{
		UserID:      42,
		ClaudeToken: "kept",
	})
	require.NoError(t, err)

	before := table20261225120000(t, x, "agent_configs")
	require.NotEmpty(t, before.Indexes)
	require.NoError(t, addHermesChat20261225120000(x))

	after := table20261225120000(t, x, "agent_configs")
	for _, column := range append(before.ColumnsSeq(), "hermes_url", "hermes_key", "hermes_enabled") {
		require.NotNilf(t, after.GetColumn(column), "column %s is missing", column)
	}
	for name, index := range before.Indexes {
		preserved, found := after.Indexes[name]
		require.Truef(t, found, "migration dropped index %s", name)
		require.Equal(t, index.Type, preserved.Type)
		require.Equal(t, index.Cols, preserved.Cols)
	}

	got := &agentConfigs20261225120000{}
	found, err := x.Where("user_id = ?", 42).Get(got)
	require.NoError(t, err)
	require.True(t, found)
	require.False(t, got.HermesEnabled)

	chat := agentChats20261225120000{
		UserID:    42,
		SessionID: "opentick-a",
	}
	_, err = x.Insert(&chat)
	require.NoError(t, err)
	chat.ID = 0
	_, err = x.Insert(&chat)
	require.Error(t, err, "a Hermes session must belong to one chat only")
}

func table20261225120000(t *testing.T, x *xorm.Engine, name string) *schemas.Table {
	t.Helper()
	tables, err := x.DBMetas()
	require.NoError(t, err)
	for _, table := range tables {
		if table.Name == name {
			return table
		}
	}
	t.Fatalf("%s table not found", name)
	return nil
}
