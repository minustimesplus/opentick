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

package hermes

import (
	"testing"

	"github.com/stretchr/testify/assert"
)

func TestApprovalEvent(t *testing.T) {
	t.Run("Tool and arguments", func(t *testing.T) {
		e := approvalEvent("p", "MCP tool 'tasks_update' on UNTRUSTED server 'x' wants to run.\n\nArguments:\n{\"id\": 1}")
		assert.Equal(t, "tasks_update", e.Tool)
		assert.JSONEq(t, `{"id":1}`, string(e.Arguments))
		assert.Empty(t, e.Detail)
	})
	// Anything not understood completely has to reach the user as it is.
	for name, command := range map[string]string{
		"Cut off":        "MCP tool 'tasks_update' on UNTRUSTED server 'x' wants to run.\n\nArguments:\n{\"id\": 1, \"title\": \"a…",
		"Text after it":  "MCP tool 'tasks_update' on UNTRUSTED server 'x' wants to run.\n\nArguments:\n{\"id\": 1}\nand more",
		"Not at the top": "Hi\nMCP tool 'tasks_update' on UNTRUSTED server 'x' wants to run.\n\nArguments:\n{}",
		"Shell command":  "rm -rf /tmp/x",
	} {
		t.Run(name, func(t *testing.T) {
			e := approvalEvent("p", command)
			assert.Empty(t, e.Tool)
			assert.Nil(t, e.Arguments)
			assert.Equal(t, command, e.Detail)
		})
	}
}

func TestToolName(t *testing.T) {
	assert.Equal(t, "tasks_list", toolName("mcp__opentick_read__tasks_list"))
	assert.Equal(t, "web_search", toolName("web_search"))
	assert.Equal(t, "mcp__odd", toolName("mcp__odd"))
}
