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

type agentConfigs20261225120000 struct {
	HermesURL     string `xorm:"varchar(500) null 'hermes_url'"`
	HermesKey     string `xorm:"text null 'hermes_key'"`
	HermesEnabled bool   `xorm:"bool not null default false 'hermes_enabled'"`
}

func (agentConfigs20261225120000) TableName() string {
	return "agent_configs"
}

type agentChats20261225120000 struct {
	ID        int64     `xorm:"bigint autoincr not null unique pk"`
	UserID    int64     `xorm:"bigint not null INDEX"`
	SessionID string    `xorm:"varchar(100) not null unique 'session_id'"`
	RunID     string    `xorm:"varchar(100) null INDEX 'run_id'"`
	Title     string    `xorm:"varchar(250) not null"`
	Created   time.Time `xorm:"created not null"`
	Updated   time.Time `xorm:"updated not null"`
}

func (agentChats20261225120000) TableName() string {
	return "agent_chats"
}

func addHermesChat20261225120000(tx *xorm.Engine) error {
	if err := partialSync(tx, agentConfigs20261225120000{}); err != nil {
		return err
	}
	return tx.Sync(agentChats20261225120000{}) //nolint:forbidigo // brand-new table, nothing to drop
}

func init() {
	migrations = append(migrations, &xormigrate.Migration{
		ID:          "20261225120000",
		Description: "Add the Hermes connection to agent_configs and the agent_chats table",
		Migrate:     addHermesChat20261225120000,
		Rollback: func(tx *xorm.Engine) error {
			return tx.DropTables(agentChats20261225120000{})
		},
	})
}
