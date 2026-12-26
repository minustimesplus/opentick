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
	"bytes"
	"encoding/json"
	"io"
	"strings"
	"testing"
	"time"

	"code.vikunja.io/api/pkg/db"
	"code.vikunja.io/api/pkg/user"

	"github.com/stretchr/testify/assert"
	"github.com/stretchr/testify/require"
	"xorm.io/xorm"
)

func contactTestSession(t *testing.T) *xorm.Session {
	db.LoadAndAssertFixtures(t)
	s := db.NewSession()
	t.Cleanup(func() { s.Close() })
	return s
}

func TestContact_KeepInTouch(t *testing.T) {
	s := contactTestSession(t)
	u := &user.User{ID: 1}

	c, err := LoadOwnedContact(s, u, 1)
	require.NoError(t, err)
	c.LastContacted = time.Date(2026, 11, 3, 15, 30, 0, 0, time.UTC)
	c.KeepInTouchDays = 90
	c.LockedFields = nil
	require.NoError(t, c.Update(s, u))
	assert.Equal(t, []string{"company"}, c.LockedFields, "imports never write these fields")

	overview, err := GetContactOverview(s, u)
	require.NoError(t, err)
	row := overview.Contacts[0]
	assert.Equal(t, 90, row.KeepInTouchDays)
	assert.Equal(t, "2026-11-03T00:00:00Z", row.LastContacted.UTC().Format(time.RFC3339))
	assert.Equal(t, []int64{1}, row.TaskIDs)
	assert.Contains(t, row.SearchText, "Royal Society", "notes are searchable")
	assert.True(t, overview.Contacts[1].LastContacted.IsZero())
}

func TestContact_AddNoteKeepsDate(t *testing.T) {
	s := contactTestSession(t)
	u := &user.User{ID: 1}
	c, err := LoadOwnedContact(s, u, 1)
	require.NoError(t, err)
	before := c.Updated

	created := time.Date(2020, 2, 3, 4, 5, 6, 0, time.UTC)
	require.NoError(t, c.AddNote(s, &ContactNote{
		Body:    "Put back",
		Created: created,
	}))
	require.NoError(t, c.AddNote(s, &ContactNote{Body: "New"}))

	stored, err := LoadOwnedContact(s, u, 1)
	require.NoError(t, err)
	require.NoError(t, stored.loadRelations(s))
	assert.True(t, stored.Updated.After(before))
	require.Len(t, stored.Notes, 3)
	for _, n := range stored.Notes {
		if n.Body == "Put back" {
			assert.True(t, n.Created.Equal(created), n.Created)
		}
		if n.Body == "New" {
			assert.WithinDuration(t, time.Now(), n.Created, time.Minute)
		}
	}
}

func TestContact_Tasks(t *testing.T) {
	u := &user.User{ID: 1}
	t.Run("link and unlink", func(t *testing.T) {
		s := contactTestSession(t)
		c, err := LoadOwnedContact(s, u, 2)
		require.NoError(t, err)
		require.NoError(t, c.LinkTask(s, u, &ContactTask{TaskID: 1}))
		require.NoError(t, c.LinkTask(s, u, &ContactTask{TaskID: 1}), "linking twice is fine")
		require.NoError(t, c.loadRelations(s))
		assert.Equal(t, []int64{1}, c.TaskIDs)

		require.NoError(t, c.UnlinkTask(s, 1))
		assert.True(t, IsErrContactEntryDoesNotExist(c.UnlinkTask(s, 1)))
		links, err := s.Where("task_id = ?", 1).Count(&ContactTask{})
		require.NoError(t, err)
		assert.EqualValues(t, 1, links, "Ada keeps the task")
	})
	t.Run("tasks the user cannot read", func(t *testing.T) {
		s := contactTestSession(t)
		c, err := LoadOwnedContact(s, u, 2)
		require.NoError(t, err)
		require.Error(t, c.LinkTask(s, u, &ContactTask{TaskID: 14}))
		require.Error(t, c.LinkTask(s, u, &ContactTask{TaskID: 99999}))
	})
	t.Run("deleting the task", func(t *testing.T) {
		s := contactTestSession(t)
		require.NoError(t, hardDeleteTask(s, &Task{ID: 1}))
		links, err := s.Where("task_id = ?", 1).Count(&ContactTask{})
		require.NoError(t, err)
		assert.Zero(t, links)
	})
}

func TestUpdateContactTag(t *testing.T) {
	u := &user.User{ID: 1}
	t.Run("rename", func(t *testing.T) {
		s := contactTestSession(t)
		tag := &ContactTag{
			ID:       1,
			Name:     " Close friends ",
			HexColor: "#4772fa",
		}
		require.NoError(t, UpdateContactTag(s, u, tag))
		c, err := LoadOwnedContact(s, u, 2)
		require.NoError(t, err)
		require.NoError(t, c.loadRelations(s))
		assert.Equal(t, []string{"Close friends"}, c.Tags)
		require.NoError(t, UpdateContactTag(s, u, &ContactTag{ID: 1, Name: "close Friends"}), "only the case changes")
	})
	t.Run("name taken", func(t *testing.T) {
		s := contactTestSession(t)
		_, err := s.Insert(&ContactTag{UserID: 1, Name: "Cinéma"})
		require.NoError(t, err)
		assert.True(t, IsErrContactTagExists(UpdateContactTag(s, u, &ContactTag{ID: 1, Name: "cinema"})))
		require.NoError(t, UpdateContactTag(s, u, &ContactTag{ID: 1, Name: "theirs"}), "another user's tag is no conflict")
	})
	t.Run("refused", func(t *testing.T) {
		s := contactTestSession(t)
		assert.True(t, IsErrContactTagDoesNotExist(UpdateContactTag(s, u, &ContactTag{ID: 2, Name: "mine"})))
		require.Error(t, UpdateContactTag(s, u, &ContactTag{ID: 1, Name: " "}))
		assert.True(t, IsErrGenericForbidden(UpdateContactTag(s, &LinkSharing{ID: 1}, &ContactTag{ID: 1, Name: "x"})))
	})
}

func TestMergeContacts(t *testing.T) {
	u := &user.User{ID: 1}
	t.Run("fills gaps and keeps what loses", func(t *testing.T) {
		s := contactTestSession(t)
		merged, err := MergeContacts(s, u, 1, []int64{2, 2, 1})
		require.NoError(t, err)

		assert.Equal(t, "Ada Lovelace", merged.FullName)
		assert.Equal(t, "Ada", merged.FirstName)
		assert.Equal(t, "Analytical Engines", merged.Company)
		assert.Equal(t, []string{"friends"}, merged.Tags)
		assert.Equal(t, []string{"Pioneers"}, merged.Groups)
		assert.Equal(t, []int64{1}, merged.TaskIDs)
		assert.Len(t, merged.Experiences, 2)
		assert.Len(t, merged.Educations, 1)
		require.Len(t, merged.Notes, 2)
		bodies := merged.Notes[0].Body + merged.Notes[1].Body
		assert.Contains(t, bodies, "company: US Navy")
		assert.Contains(t, bodies, "Met at the Royal Society")

		require.NoError(t, s.Commit())
		db.AssertMissing(t, "contacts", map[string]any{"id": 2})
		db.AssertMissing(t, "contact_tag_links", map[string]any{"contact_id": 2})
		db.AssertMissing(t, "contact_experiences", map[string]any{"contact_id": 2})
	})
	t.Run("empty fields and the photo", func(t *testing.T) {
		s := contactTestSession(t)
		_, err := s.ID(2).Cols("image_file_id", "phone", "keep_in_touch_days").Update(&Contact{
			ImageFileID:     1,
			Phone:           "+1 555",
			KeepInTouchDays: 30,
		})
		require.NoError(t, err)
		merged, err := MergeContacts(s, u, 3, []int64{2})
		require.NoError(t, err)
		assert.Equal(t, "+1 555", merged.Phone)
		assert.Equal(t, "https://www.linkedin.com/in/grace", merged.LinkedinURL)
		assert.Equal(t, 30, merged.KeepInTouchDays)
		assert.True(t, merged.HasPhoto)
		require.NoError(t, s.Commit())
		db.AssertExists(t, "files", map[string]any{"id": 1}, false)
	})
	t.Run("refused", func(t *testing.T) {
		s := contactTestSession(t)
		_, err := MergeContacts(s, u, 1, []int64{4})
		assert.True(t, IsErrContactDoesNotExist(err))
		_, err = MergeContacts(s, u, 4, []int64{1})
		assert.True(t, IsErrContactDoesNotExist(err))
		_, err = MergeContacts(s, u, 1, []int64{1})
		assert.True(t, IsErrContactIDsEmpty(err), "a contact cannot be merged with itself")
		_, err = MergeContacts(s, &LinkSharing{ID: 1}, 1, []int64{2})
		require.Error(t, err)
	})
}

func TestExportContacts(t *testing.T) {
	s := contactTestSession(t)
	var buf bytes.Buffer
	wr := zip.NewWriter(&buf)
	require.NoError(t, exportContacts(s, &user.User{ID: 1}, wr))
	require.NoError(t, wr.Close())

	r, err := zip.NewReader(bytes.NewReader(buf.Bytes()), int64(buf.Len()))
	require.NoError(t, err)
	f, err := r.Open("contacts.json")
	require.NoError(t, err)
	data, err := io.ReadAll(f)
	require.NoError(t, err)
	assert.NotContains(t, string(data), "Someone")

	bundle := &ContactBundle{}
	require.NoError(t, json.Unmarshal(data, bundle))
	require.Len(t, bundle.Contacts, 3)
	assert.Equal(t, "opentick-1", bundle.Contacts[0].ImportID)
	assert.Equal(t, []int64{1}, bundle.Contacts[0].TaskIDs)

	// Another account can import it again.
	res, err := ImportContactBundle(s, &user.User{ID: 2}, bundle)
	require.NoError(t, err)
	assert.Equal(t, 3, res.Created)
	overview, err := GetContactOverview(s, &user.User{ID: 2})
	require.NoError(t, err)
	assert.Contains(t, overview.Contacts[0].SearchText, "Royal Society")
}

const testVcards = "BEGIN:VCARD\r\nVERSION:3.0\r\nFN:Ada L.\r\nEMAIL;TYPE=INTERNET:ADA@example.com\r\n" +
	"TEL;TYPE=CELL:+44 20 1234\r\nORG:Other Company\r\nEND:VCARD\r\n" +
	"BEGIN:VCARD\r\nVERSION:3.0\r\nN:Curie;Marie;;;\r\nFN:Marie Curie\r\nORG:Sorbonne\\, Paris;Physics\r\n" +
	"item1.EMAIL;TYPE=INTERNET:marie@old.example\r\nitem2.EMAIL;TYPE=INTERNET;TYPE=pref:marie@example.com\r\n" +
	"ADR;TYPE=HOME:;;1 rue Cuvier;Paris;;75005;France\r\nBDAY;X-APPLE-OMIT-YEAR=1604:1604-11-07\r\n" +
	"URL:https://www.linkedin.com/in/marie/\r\nNOTE:Two Nobel\r\n  prizes\\nPhysics\\, chemistry\r\n" +
	"CATEGORIES:myContacts,Friends,Science\r\nPHOTO;VALUE=uri:https://example.com/photo.jpg\r\nEND:VCARD\r\n" +
	"BEGIN:VCARD\nVERSION:2.1\nN;CHARSET=UTF-8;ENCODING=QUOTED-PRINTABLE:Fran=C3=A7ois;Ren=C3=A9\nTEL;CELL;PREF:06 12\nBDAY:19700102\nEND:VCARD\n" +
	"BEGIN:VCARD\nVERSION:4.0\nTEL:123\nEND:VCARD\n"

func TestImportVcards(t *testing.T) {
	s := contactTestSession(t)
	u := &user.User{ID: 1}
	res, err := ImportVcards(s, u, testVcards)
	require.NoError(t, err)
	assert.Equal(t, 2, res.Created)
	assert.Equal(t, 1, res.Updated)
	assert.Equal(t, 1, res.Skipped, "nothing identifies a lone phone number")

	ada, err := LoadOwnedContact(s, u, 1)
	require.NoError(t, err)
	assert.Equal(t, "Ada Lovelace", ada.FullName, "filled fields stay")
	assert.Equal(t, "Analytical Engines", ada.Company)
	assert.Equal(t, "+44 20 1234", ada.Phone)

	contacts, err := loadFullContacts(s, 1, nil)
	require.NoError(t, err)
	byName := map[string]*Contact{}
	for _, c := range contacts {
		byName[c.FullName] = c
	}
	marie := byName["Marie Curie"]
	require.NotNil(t, marie)
	assert.Equal(t, "Sorbonne, Paris", marie.Company)
	assert.Equal(t, "marie@example.com", marie.Email)
	assert.Equal(t, "Paris, France", marie.Location)
	assert.Equal(t, "11-07", marie.Birthday)
	assert.Equal(t, "https://www.linkedin.com/in/marie", marie.LinkedinURL)
	assert.Equal(t, []string{"Science", "friends"}, marie.Tags)
	assert.Equal(t, ContactSourceVcard, marie.Source)
	assert.False(t, marie.HasPhoto, "photo URLs are not fetched")
	require.Len(t, marie.Notes, 1)
	assert.Equal(t, "Two Nobel prizes\nPhysics, chemistry\nmarie@old.example", marie.Notes[0].Body)

	rene := byName["René François"]
	require.NotNil(t, rene)
	assert.Equal(t, "06 12", rene.Phone)
	assert.Equal(t, "1970-01-02", rene.Birthday)

	again, err := ImportVcards(s, u, testVcards)
	require.NoError(t, err)
	assert.Zero(t, again.Created, "a second import changes nothing")
	require.NoError(t, marie.loadRelations(s))
	assert.Len(t, marie.Notes, 1)

	_, err = ImportVcards(s, u, "name,email")
	assert.True(t, IsErrContactImportEmpty(err))
	_, err = ImportVcards(s, &LinkSharing{ID: 1}, testVcards)
	assert.True(t, IsErrGenericForbidden(err))
}

func TestExportVcards(t *testing.T) {
	s := contactTestSession(t)
	u := &user.User{ID: 1}
	_, err := s.ID(1).Cols("birthday", "about").Update(&Contact{
		Birthday: "12-10",
		About:    strings.Repeat("Notes; é, ", 30),
	})
	require.NoError(t, err)
	data, err := ExportVcards(s, u)
	require.NoError(t, err)
	assert.NotContains(t, string(data), "Someone")
	for _, line := range strings.Split(string(data), "\r\n") {
		assert.LessOrEqual(t, len(line), 75)
	}

	own, err := ImportVcards(s, u, string(data))
	require.NoError(t, err)
	assert.Zero(t, own.Created)
	ada, err := LoadOwnedContact(s, u, 1)
	require.NoError(t, err)
	require.NoError(t, ada.loadRelations(s))
	assert.Len(t, ada.Notes, 1, "the joined note is not added again")

	res, err := ImportVcards(s, &user.User{ID: 2}, string(data))
	require.NoError(t, err)
	assert.Equal(t, 3, res.Created)
	contacts, err := loadFullContacts(s, 2, nil)
	require.NoError(t, err)
	found := false
	for _, c := range contacts {
		if c.FullName != "Ada Lovelace" {
			continue
		}
		found = true
		assert.Equal(t, "12-10", c.Birthday)
		assert.Equal(t, "ada@example.com", c.Email)
		assert.Equal(t, "London, England, United Kingdom", c.Location)
		assert.Contains(t, c.Notes[0].Body, "Notes; é, Notes; é")
		assert.Contains(t, c.Notes[0].Body, "Met at the Royal Society")
	}
	assert.True(t, found)

	_, err = ExportVcards(s, &LinkSharing{ID: 1})
	assert.True(t, IsErrGenericForbidden(err))
}
