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

package apiv2

import (
	"io"
	"net/http"
	"net/http/httptest"
	"testing"

	"github.com/stretchr/testify/assert"
	"github.com/stretchr/testify/require"
)

func TestVoiceTranscription(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		assert.Equal(t, "secret", r.Header.Get("Authorization"))
		b, err := io.ReadAll(r.Body)
		assert.NoError(t, err)
		switch r.Method + " " + r.URL.Path {
		case "POST /upload":
			assert.Equal(t, "recording", string(b))
			_, _ = io.WriteString(w, `{"upload_url":"https://example.org/clip"}`)
		case "POST /transcript":
			assert.JSONEq(t, `{"audio_url":"https://example.org/clip","speech_models":["assemblyai-stt-3-7"],"language_detection":true}`, string(b))
			_, _ = io.WriteString(w, `{"id":"abc","status":"queued"}`)
		case "GET /transcript/abc":
			_, _ = io.WriteString(w, `{"status":"completed","text":" Hello! "}`)
		default:
			t.Errorf("unexpected path %s", r.URL.Path)
		}
	}))
	defer server.Close()
	client := assemblyClient{key: "secret", base: server.URL, http: server.Client()}
	text, err := client.transcribe(t.Context(), []byte("recording"))
	require.NoError(t, err)
	assert.Equal(t, "Hello!", text)
}
