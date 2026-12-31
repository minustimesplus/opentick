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
	"testing"
	"time"

	"code.vikunja.io/api/pkg/db"
	"code.vikunja.io/api/pkg/models"
	"code.vikunja.io/api/pkg/modules/auth/oauth2server"
	"code.vikunja.io/api/pkg/user"

	"github.com/stretchr/testify/assert"
	"github.com/stretchr/testify/require"
)

// newPresetMCPClient signs in with a token made from an MCP settings preset, as the settings page makes it.
func newPresetMCPClient(t *testing.T, preset string) *mcpClient {
	t.Helper()
	e, err := setupTestEnv()
	require.NoError(t, err)
	permissions, ok := oauth2server.PermissionsForPreset(preset)
	require.True(t, ok, preset)
	s := db.NewSession()
	defer s.Close()
	owner, err := user.GetUserByID(s, 1)
	require.NoError(t, err)
	token := &models.APIToken{
		Title:          preset,
		APIPermissions: permissions,
		ExpiresAt:      time.Now().Add(time.Hour),
	}
	require.NoError(t, token.Create(s, owner))
	require.NoError(t, s.Commit())
	return newMCPClientOn(t, e, token.Token)
}

// A read-only token finds people; a write-only token changes them and nothing it does only reads.
func TestMCP_Presets_ReadOnlyAndWrite(t *testing.T) {
	read := newPresetMCPClient(t, "read_only").toolNames()
	for _, name := range []string{"search_contacts", "get_contact", "distinct_values", "list_tags", "habits_list", "countdowns_list", "tasks_list"} {
		assert.True(t, read[name], "read-only token lacks %s", name)
	}
	for _, name := range []string{"create_contact", "delete_contact", "habits_create", "tasks_create", "tasks_update"} {
		assert.False(t, read[name], "read-only token has %s", name)
	}

	write := newPresetMCPClient(t, "write").toolNames()
	for _, name := range []string{"create_contact", "update_contact", "delete_contact", "add_note", "habits_create", "habits_checkins_set", "countdowns_create", "weights_set", "tasks_create", "tasks_update"} {
		assert.True(t, write[name], "write token lacks %s", name)
	}
	for _, name := range []string{"search_contacts", "get_contact", "habits_list", "tasks_list"} {
		assert.False(t, write[name], "write token has %s", name)
	}
}

func TestMCP_Tools_HabitLifecycle(t *testing.T) {
	c := newAllScopesMCPClient(t)
	var habit map[string]any
	toolResultJSON(t, c.callTool("habits_create", map[string]any{"title": "Drink water", "goal": 8, "unit": "glasses"}), &habit)
	id := habit["id"]
	require.NotNil(t, id)

	date := time.Now().Format(time.DateOnly)
	res := c.callTool("habits_checkins_set", map[string]any{"id": id, "date": date, "value": 3})
	require.NotContains(t, res, "isError", toolResultText(t, res))
	assert.Contains(t, toolResultText(t, c.callTool("habits_checkins_list", map[string]any{"id": id, "from": date, "to": date})), date)

	res = c.callTool("habits_update", map[string]any{"id": id, "title": "Drink more water"})
	require.NotContains(t, res, "isError", toolResultText(t, res))
	toolResultJSON(t, c.callTool("habits_read", map[string]any{"id": id}), &habit)
	assert.Equal(t, "Drink more water", habit["title"])

	require.NotContains(t, c.callTool("habits_delete", map[string]any{"id": id}), "isError")
	assert.Equal(t, true, c.callTool("habits_read", map[string]any{"id": id})["isError"])
}

func TestMCP_Tools_ContactNoteAndDelete(t *testing.T) {
	c := newAllScopesMCPClient(t)
	var contact map[string]any
	toolResultJSON(t, c.callTool("create_contact", map[string]any{"full_name": "Ada Example"}), &contact)
	id := contact["id"]
	require.NotNil(t, id)

	res := c.callTool("add_note", map[string]any{"id": id, "body": "Met at the conference"})
	require.NotContains(t, res, "isError", toolResultText(t, res))
	var full struct {
		Notes []struct {
			ID   float64 `json:"id"`
			Body string  `json:"body"`
		} `json:"notes"`
	}
	toolResultJSON(t, c.callTool("get_contact", map[string]any{"id": id}), &full)
	require.Len(t, full.Notes, 1)

	res = c.callTool("update_note", map[string]any{"id": id, "entry": full.Notes[0].ID, "body": "Met in Paris"})
	require.NotContains(t, res, "isError", toolResultText(t, res))
	require.NotContains(t, c.callTool("delete_note", map[string]any{"id": id, "entry": full.Notes[0].ID}), "isError")

	require.NotContains(t, c.callTool("delete_contact", map[string]any{"id": id}), "isError")
	assert.Equal(t, true, c.callTool("get_contact", map[string]any{"id": id})["isError"])
}
