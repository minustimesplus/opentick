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
	"net/http"
	"testing"

	"github.com/stretchr/testify/require"
)

func TestVoiceEndpoint(t *testing.T) {
	e, err := setupTestEnv()
	require.NoError(t, err)
	const path = "/api/v2/voice/transcribe"
	const mime = "application/octet-stream"
	const clip = "0000ftypM4A "
	t.Setenv("ASSEMBLYAI_API_KEY", "")
	res := humaRequest(t, e, http.MethodPost, path, clip, "", mime)
	require.Equal(t, http.StatusUnauthorized, res.Code, res.Body.String())
	token := humaTokenFor(t, &testuser1)
	res = humaRequest(t, e, http.MethodPost, path, clip, token, mime)
	require.Equal(t, http.StatusServiceUnavailable, res.Code, res.Body.String())
	t.Setenv("ASSEMBLYAI_API_KEY", "fake")
	res = humaRequest(t, e, http.MethodPost, path, "not audio", token, mime)
	require.Equal(t, http.StatusBadRequest, res.Code, res.Body.String())
}
