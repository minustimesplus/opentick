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
	"src.techknowlogick.com/xormigrate"
	"xorm.io/xorm"
)

type agentChats20261231120000 struct {
	Main bool `xorm:"bool not null default false 'main'"`
}

func (agentChats20261231120000) TableName() string {
	return "agent_chats"
}

func addMainAgentChat20261231120000(tx *xorm.Engine) error {
	if err := partialSync(tx, agentChats20261231120000{}); err != nil {
		return err
	}

	// The conversation each user wrote in last goes on as the lasting one.
	chats := []struct {
		ID     int64
		UserID int64
	}{}
	err := tx.Table("agent_chats").Cols("id", "user_id").
		Where("run_id IS NOT NULL AND run_id != ''").
		OrderBy("updated DESC, id DESC").Find(&chats)
	if err != nil {
		return err
	}
	seen := map[int64]bool{}
	for _, chat := range chats {
		if seen[chat.UserID] {
			continue
		}
		seen[chat.UserID] = true
		_, err := tx.Where("id = ?", chat.ID).Cols("main").Update(&agentChats20261231120000{Main: true})
		if err != nil {
			return err
		}
	}
	return nil
}

func init() {
	migrations = append(migrations, &xormigrate.Migration{
		ID:          "20261231120000",
		Description: "Make one Hermes conversation of each user the lasting one",
		Migrate:     addMainAgentChat20261231120000,
		Rollback: func(_ *xorm.Engine) error {
			return nil
		},
	})
}
