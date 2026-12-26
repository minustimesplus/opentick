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
	"strings"
	"time"

	"code.vikunja.io/api/pkg/web"

	"xorm.io/xorm"
)

// MergeContacts merges other contacts of the user into the contact with the
// given id and deletes them. What the kept contact has wins; the others only
// fill its gaps. A value that loses is written into a note, so nothing is lost.
func MergeContacts(s *xorm.Session, a web.Auth, id int64, otherIDs []int64) (*Contact, error) {
	keep, err := LoadOwnedContact(s, a, id)
	if err != nil {
		return nil, err
	}
	if err := keep.loadRelations(s); err != nil {
		return nil, err
	}

	seen := map[int64]bool{id: true}
	others := []*Contact{}
	for _, otherID := range otherIDs {
		if seen[otherID] {
			continue
		}
		seen[otherID] = true
		other, err := LoadOwnedContact(s, a, otherID)
		if err != nil {
			return nil, err
		}
		if err := other.loadRelations(s); err != nil {
			return nil, err
		}
		others = append(others, other)
	}
	if len(others) == 0 {
		return nil, ErrContactIDsEmpty{}
	}

	for _, other := range others {
		if err := keep.absorb(s, other); err != nil {
			return nil, err
		}
	}
	keep.FirstName, keep.LastName = splitContactName(keep.FullName)
	keep.Updated = time.Now()
	if _, err := s.ID(keep.ID).AllCols().NoAutoTime().Update(keep); err != nil {
		return nil, err
	}
	if err := deleteContacts(s, others); err != nil {
		return nil, err
	}
	if err := keep.load(s); err != nil {
		return nil, err
	}
	return keep, keep.loadRelations(s)
}

// absorb moves everything of other that c lacks to c. It leaves c's own row
// and the deletion of other to the caller.
func (c *Contact) absorb(s *xorm.Session, other *Contact) error {
	lost := c.absorbFields(other)
	if err := c.absorbHistory(s, other); err != nil {
		return err
	}
	if len(lost) > 0 {
		now := time.Now()
		_, err := s.NoAutoTime().Insert(&ContactNote{
			ContactID: c.ID,
			Body:      other.Name + "\n" + strings.Join(lost, "\n"),
			Created:   now,
			Updated:   now,
		})
		if err != nil {
			return err
		}
	}
	if _, err := s.Where("contact_id = ?", other.ID).Cols("contact_id").Update(&ContactNote{ContactID: c.ID}); err != nil {
		return err
	}
	return c.absorbLinks(s, other)
}

// absorbFields fills c's empty fields and returns the values of other that
// differ from the ones c keeps, as "field: value" lines.
func (c *Contact) absorbFields(other *Contact) (lost []string) {
	for _, name := range contactEditableFields {
		field := c.editableField(name)
		value := *other.editableField(name)
		switch {
		case value == "":
		case *field == "":
			*field = value
			if other.isLocked(name) {
				c.lock(name)
			}
		case FoldContactText(*field) != FoldContactText(value):
			lost = append(lost, name+": "+value)
		}
	}
	if c.ImageFileID == 0 && other.ImageFileID != 0 {
		c.ImageFileID = other.ImageFileID
		// The file changes hands, so deleting other must not delete it.
		other.ImageFileID = 0
		if other.isLocked(ContactLockPhoto) {
			c.lock(ContactLockPhoto)
		}
	}
	if other.LastContacted.After(c.LastContacted) {
		c.LastContacted = other.LastContacted
	}
	if c.KeepInTouchDays == 0 {
		c.KeepInTouchDays = other.KeepInTouchDays
	}
	if c.RawData == "" {
		c.RawData = other.RawData
	}
	if c.ImportID == "" {
		c.ImportID = other.ImportID
	}
	return lost
}

// absorbHistory appends the jobs and schools of other that c does not list yet.
func (c *Contact) absorbHistory(s *xorm.Session, other *Contact) error {
	jobs := map[string]bool{}
	for _, e := range c.Experiences {
		jobs[FoldContactText(e.Company)+"|"+FoldContactText(e.Title)] = true
	}
	for _, e := range other.Experiences {
		key := FoldContactText(e.Company) + "|" + FoldContactText(e.Title)
		if jobs[key] {
			continue
		}
		jobs[key] = true
		e.ContactID = c.ID
		e.SortOrder = len(c.Experiences)
		if _, err := s.ID(e.ID).Cols("contact_id", "sort_order").Update(e); err != nil {
			return err
		}
		c.Experiences = append(c.Experiences, e)
	}
	schools := map[string]bool{}
	for _, e := range c.Educations {
		schools[FoldContactText(e.School)+"|"+FoldContactText(e.Degree)] = true
	}
	for _, e := range other.Educations {
		key := FoldContactText(e.School) + "|" + FoldContactText(e.Degree)
		if schools[key] {
			continue
		}
		schools[key] = true
		e.ContactID = c.ID
		e.SortOrder = len(c.Educations)
		if _, err := s.ID(e.ID).Cols("contact_id", "sort_order").Update(e); err != nil {
			return err
		}
		c.Educations = append(c.Educations, e)
	}
	for _, lock := range []string{ContactLockExperiences, ContactLockEducations} {
		if other.isLocked(lock) {
			c.lock(lock)
		}
	}
	return nil
}

// absorbLinks copies the tags, groups and tasks of other that c lacks. The
// links of other go away with it.
func (c *Contact) absorbLinks(s *xorm.Session, other *Contact) error {
	missing := func(has *[]int64, ids []int64) []int64 {
		known := map[int64]bool{}
		for _, id := range *has {
			known[id] = true
		}
		out := []int64{}
		for _, id := range ids {
			if !known[id] {
				out = append(out, id)
			}
		}
		*has = append(*has, out...)
		return out
	}
	for _, id := range missing(&c.TagIDs, other.TagIDs) {
		if _, err := s.Insert(&ContactTagLink{ContactID: c.ID, TagID: id}); err != nil {
			return err
		}
	}
	for _, id := range missing(&c.GroupIDs, other.GroupIDs) {
		if _, err := s.Insert(&ContactGroupMember{ContactID: c.ID, GroupID: id}); err != nil {
			return err
		}
	}
	for _, id := range missing(&c.TaskIDs, other.TaskIDs) {
		if _, err := s.Insert(&ContactTask{ContactID: c.ID, TaskID: id}); err != nil {
			return err
		}
	}
	return nil
}
