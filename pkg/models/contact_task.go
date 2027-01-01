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
	"time"

	"code.vikunja.io/api/pkg/web"

	"xorm.io/xorm"
)

// ContactTask links a task to a contact, like "Call Anna" to Anna.
type ContactTask struct {
	ID        int64     `xorm:"bigint autoincr not null unique pk" json:"-"`
	ContactID int64     `xorm:"bigint not null unique(contact_task)" json:"contact_id" readOnly:"true"`
	TaskID    int64     `xorm:"bigint not null unique(contact_task) index" json:"task_id" minimum:"1" doc:"The task to link. You need to be able to read it."`
	Created   time.Time `xorm:"created not null" json:"created" readOnly:"true"`
}

// TableName returns the table name for the tasks linked to contacts.
func (*ContactTask) TableName() string {
	return "contact_tasks"
}

// LinkTask links a task a can read to the contact. Linking it again changes
// nothing. Callers must have checked CanUpdate on the contact.
func (c *Contact) LinkTask(s *xorm.Session, a web.Auth, link *ContactTask) error {
	task := &Task{ID: link.TaskID}
	can, _, err := task.CanRead(s, a)
	if err != nil {
		return err
	}
	if !can {
		return ErrTaskDoesNotExist{ID: link.TaskID}
	}
	link.ID = 0
	link.ContactID = c.ID
	existing := &ContactTask{}
	has, err := s.Where("contact_id = ? AND task_id = ?", c.ID, link.TaskID).Get(existing)
	if err != nil {
		return err
	}
	if has {
		*link = *existing
		return nil
	}
	if _, err := s.Insert(link); err != nil {
		return err
	}
	return c.touch(s)
}

// UnlinkTask removes a task from the contact. The task itself stays. Callers
// must have checked CanUpdate on the contact.
func (c *Contact) UnlinkTask(s *xorm.Session, taskID int64) error {
	deleted, err := s.Where("contact_id = ? AND task_id = ?", c.ID, taskID).Delete(&ContactTask{})
	if err != nil {
		return err
	}
	if deleted == 0 {
		return ErrContactEntryDoesNotExist{ID: taskID}
	}
	return c.touch(s)
}
