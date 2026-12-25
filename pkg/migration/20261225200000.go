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

type agentConfigs20261225200000 struct {
	HermesWatchMail bool      `xorm:"bool not null default false 'hermes_watch_mail'"`
	HermesWatchedAt time.Time `xorm:"datetime null 'hermes_watched_at'"`
}

func (agentConfigs20261225200000) TableName() string {
	return "agent_configs"
}

type agentChats20261225200000 struct {
	Opening string `xorm:"longtext null 'opening'"`
	Unread  bool   `xorm:"bool not null default false 'unread'"`
}

func (agentChats20261225200000) TableName() string {
	return "agent_chats"
}

func addAgentMail20261225200000(tx *xorm.Engine) error {
	if err := partialSync(tx, agentConfigs20261225200000{}); err != nil {
		return err
	}
	return partialSync(tx, agentChats20261225200000{})
}

func init() {
	migrations = append(migrations, &xormigrate.Migration{
		ID:          "20261225200000",
		Description: "Let Hermes start chats about new email",
		Migrate:     addAgentMail20261225200000,
		Rollback: func(_ *xorm.Engine) error {
			return nil
		},
	})
}
