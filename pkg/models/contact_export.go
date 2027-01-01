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
	"archive/zip"
	"encoding/json"
	"fmt"
	"strconv"

	"code.vikunja.io/api/pkg/user"
	"code.vikunja.io/api/pkg/utils"

	"xorm.io/xorm"
)

func (c *Contact) exportImportID() string {
	if c.ImportID != "" {
		return c.ImportID
	}
	return "opentick-" + strconv.FormatInt(c.ID, 10)
}

// contactBundleOf returns all contacts of a user as a bundle, which
// ImportContactBundle reads back.
func contactBundleOf(s *xorm.Session, contacts []*Contact, userID int64) (*ContactBundle, error) {
	groups, err := listContactGroups(s, userID)
	if err != nil {
		return nil, err
	}
	tags, err := listContactTags(s, userID)
	if err != nil {
		return nil, err
	}
	// loadFullContacts leaves the raw payloads out.
	raw := []*Contact{}
	if err := s.Where("user_id = ?", userID).Cols("id", "raw_data").Find(&raw); err != nil {
		return nil, err
	}
	rawByID := make(map[int64]string, len(raw))
	for _, c := range raw {
		rawByID[c.ID] = c.RawData
	}

	bundle := &ContactBundle{Contacts: make([]*ContactBundleContact, 0, len(contacts))}
	for _, g := range groups {
		bundle.Groups = append(bundle.Groups, &ContactBundleGroup{
			Name:        g.Name,
			HexColor:    g.HexColor,
			Description: g.Description,
		})
	}
	for _, t := range tags {
		bundle.Tags = append(bundle.Tags, &ContactBundleTag{
			Name:     t.Name,
			HexColor: t.HexColor,
		})
	}
	for _, c := range contacts {
		bc := &ContactBundleContact{
			ImportID:        c.exportImportID(),
			FirstName:       c.FirstName,
			LastName:        c.LastName,
			FullName:        c.FullName,
			Headline:        c.Headline,
			Company:         c.Company,
			Title:           c.Title,
			Location:        c.Location,
			Email:           c.Email,
			Phone:           c.Phone,
			LinkedinURL:     c.LinkedinURL,
			Birthday:        c.Birthday,
			About:           c.About,
			LastContacted:   c.LastContacted,
			KeepInTouchDays: c.KeepInTouchDays,
			Source:          c.Source,
			RawData:         rawByID[c.ID],
			LockedFields:    c.LockedFields,
			Created:         c.Created,
			Updated:         c.Updated,
			Experiences:     c.Experiences,
			Educations:      c.Educations,
			Tags:            c.Tags,
			Groups:          c.Groups,
			TaskIDs:         c.TaskIDs,
		}
		for _, n := range c.Notes {
			bc.Notes = append(bc.Notes, &ContactBundleNote{
				Body:    n.Body,
				Created: n.Created,
				Updated: n.Updated,
			})
		}
		bundle.Contacts = append(bundle.Contacts, bc)
	}
	return bundle, nil
}

// exportContacts writes the user's contacts to contacts.json and their photos
// to contact-photos/<contact id>.jpg.
func exportContacts(s *xorm.Session, u *user.User, wr *zip.Writer) error {
	contacts, err := loadFullContacts(s, u.ID, nil)
	if err != nil {
		return err
	}
	bundle, err := contactBundleOf(s, contacts, u.ID)
	if err != nil {
		return err
	}
	data, err := json.Marshal(bundle)
	if err != nil {
		return err
	}
	if err := utils.WriteBytesToZip("contacts.json", data, wr); err != nil {
		return err
	}
	for _, c := range contacts {
		if c.ImageFileID == 0 {
			continue
		}
		photo, err := c.Photo()
		if IsErrContactHasNoPhoto(err) {
			continue
		}
		if err != nil {
			return fmt.Errorf("could not export the photo of contact %d: %w", c.ID, err)
		}
		// The contact id, not the import id, which comes from outside and could hold a path.
		if err := utils.WriteBytesToZip("contact-photos/"+strconv.FormatInt(c.ID, 10)+".jpg", photo, wr); err != nil {
			return err
		}
	}
	return nil
}
