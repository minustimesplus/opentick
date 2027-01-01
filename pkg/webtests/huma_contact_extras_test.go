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

package webtests

import (
	"encoding/json"
	"net/http"
	"testing"

	"code.vikunja.io/api/pkg/db"

	"github.com/stretchr/testify/assert"
	"github.com/stretchr/testify/require"
)

func TestHumaContact_Extras(t *testing.T) {
	testHandler := webHandlerTestV2{
		user: &testuser1,
		t:    t,
	}
	refused := func(t *testing.T, code int, method, path, body string) {
		t.Helper()
		_, err := testHandler.serve(method, path, body)
		require.Error(t, err)
		assert.Equal(t, code, getHTTPErrorCode(err))
	}

	t.Run("Tasks", func(t *testing.T) {
		rec, err := testHandler.serve(http.MethodPost, "/api/v2/contacts/2/tasks", `{"task_id":1}`)
		require.NoError(t, err)
		assert.Equal(t, http.StatusOK, rec.Code)
		db.AssertExists(t, "contact_tasks", map[string]any{"contact_id": 2, "task_id": 1}, false)

		refused(t, http.StatusNotFound, http.MethodPost, "/api/v2/contacts/2/tasks", `{"task_id":99999}`)
		refused(t, http.StatusNotFound, http.MethodPost, "/api/v2/contacts/2/tasks", `{"task_id":14}`)
		refused(t, http.StatusNotFound, http.MethodPost, "/api/v2/contacts/4/tasks", `{"task_id":1}`)
		refused(t, http.StatusNotFound, http.MethodDelete, "/api/v2/contacts/4/tasks/13", "")

		rec, err = testHandler.serve(http.MethodDelete, "/api/v2/contacts/2/tasks/1", "")
		require.NoError(t, err)
		assert.Equal(t, http.StatusNoContent, rec.Code)
		db.AssertMissing(t, "contact_tasks", map[string]any{"contact_id": 2})
	})

	t.Run("Keep in touch", func(t *testing.T) {
		rec, err := testHandler.serve(http.MethodPatch, "/api/v2/contacts/3", `{"last_contacted":"2026-12-01T00:00:00Z","keep_in_touch_days":30}`)
		require.NoError(t, err)
		assert.Contains(t, rec.Body.String(), `"keep_in_touch_days":30`)
		assert.Contains(t, rec.Body.String(), `"last_contacted":"2026-12-01T00:00:00Z"`)
		assert.Contains(t, rec.Body.String(), `"locked_fields":[]`)
		refused(t, http.StatusUnprocessableEntity, http.MethodPatch, "/api/v2/contacts/3", `{"keep_in_touch_days":-1}`)
	})

	t.Run("Rename a tag", func(t *testing.T) {
		rec, err := testHandler.serve(http.MethodPut, "/api/v2/contact-tags/1", `{"name":"close friends"}`)
		require.NoError(t, err)
		assert.Contains(t, rec.Body.String(), `"name":"close friends"`)
		_, err = testHandler.serve(http.MethodPost, "/api/v2/contacts/bulk/tag", `{"tag":"family","contact_ids":[1]}`)
		require.NoError(t, err)
		refused(t, http.StatusConflict, http.MethodPut, "/api/v2/contact-tags/1", `{"name":"Family"}`)
		refused(t, http.StatusNotFound, http.MethodPut, "/api/v2/contact-tags/2", `{"name":"mine"}`)
	})

	t.Run("vCard", func(t *testing.T) {
		rec, err := testHandler.serve(http.MethodGet, "/api/v2/contacts/export/vcard", "")
		require.NoError(t, err)
		assert.Equal(t, "text/vcard; charset=utf-8", rec.Result().Header.Get("Content-Type"))
		assert.Contains(t, rec.Body.String(), "FN:Ada Lovelace\r\n")
		assert.NotContains(t, rec.Body.String(), "Someone Else")

		body, err := json.Marshal(map[string]string{"vcard": "BEGIN:VCARD\nFN:Alan Turing\nEND:VCARD\n"})
		require.NoError(t, err)
		rec, err = testHandler.serve(http.MethodPost, "/api/v2/contacts/import/vcard", string(body))
		require.NoError(t, err)
		assert.Contains(t, rec.Body.String(), `"created":1`)
		refused(t, http.StatusBadRequest, http.MethodPost, "/api/v2/contacts/import/vcard", `{"vcard":"nothing"}`)
	})

	t.Run("Merge", func(t *testing.T) {
		refused(t, http.StatusNotFound, http.MethodPost, "/api/v2/contacts/1/merge", `{"contact_ids":[4]}`)
		refused(t, http.StatusNotFound, http.MethodPost, "/api/v2/contacts/4/merge", `{"contact_ids":[1]}`)
		rec, err := testHandler.serve(http.MethodPost, "/api/v2/contacts/1/merge", `{"contact_ids":[2]}`)
		require.NoError(t, err)
		assert.Equal(t, http.StatusOK, rec.Code)
		assert.Contains(t, rec.Body.String(), `"full_name":"Ada Lovelace"`)
		db.AssertMissing(t, "contacts", map[string]any{"id": 2})
		db.AssertExists(t, "contacts", map[string]any{"id": 4}, false)
	})
}
