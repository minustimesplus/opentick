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
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"net/url"
	"os"
	"strings"
	"sync"
	"time"

	"code.vikunja.io/api/pkg/user"
	"github.com/danielgtaylor/huma/v2"
)

func init() { AddRouteRegistrar(RegisterVoiceRoutes) }

func RegisterVoiceRoutes(api huma.API) {
	Register(api, huma.Operation{
		OperationID: "voice-transcribe", Method: http.MethodPost, Path: "/voice/transcribe", Tags: []string{"voice"},
		Summary: "Transcribe a microphone recording", Description: "Accepts up to 5 MiB of WebM or M4A audio and sends it to AssemblyAI in the EU. Requires a configured server and a signed-in user.",
		MaxBodyBytes: 5 << 20, DefaultStatus: http.StatusOK,
	}, transcribeVoice)
}

type voiceInput struct {
	RawBody []byte `contentType:"application/octet-stream"`
}
type voiceText struct {
	Text string `json:"text" doc:"Editable plain text from the recording."`
}

// Bound paid submissions independently of the general API request limit.
var voiceQuota = struct {
	sync.Mutex
	counts map[int64]int
	reset  time.Time
}{}

func allowVoice(id int64) bool {
	voiceQuota.Lock()
	defer voiceQuota.Unlock()
	if time.Now().After(voiceQuota.reset) {
		voiceQuota.reset = time.Now().Add(time.Minute)
		voiceQuota.counts = make(map[int64]int)
	}
	if voiceQuota.counts[id] >= 10 {
		return false
	}
	voiceQuota.counts[id]++
	return true
}

func transcribeVoice(ctx context.Context, in *voiceInput) (*singleBody[voiceText], error) {
	a, err := authFromCtx(ctx)
	if err != nil {
		return nil, err
	}
	if _, ok := a.(*user.User); !ok {
		return nil, huma.Error403Forbidden("Sign in to use dictation.")
	}
	key := strings.TrimSpace(os.Getenv("ASSEMBLYAI_API_KEY"))
	if key == "" {
		return nil, huma.Error503ServiceUnavailable("Dictation is not configured on this server.")
	}
	audio := in.RawBody
	if len(audio) < 12 || (!bytes.HasPrefix(audio, []byte{0x1a, 0x45, 0xdf, 0xa3}) && string(audio[4:8]) != "ftyp") {
		return nil, huma.Error400BadRequest("Expected a WebM or M4A recording.")
	}
	if !allowVoice(a.GetID()) {
		return nil, huma.Error429TooManyRequests("Too many recordings. Try again in a minute.")
	}
	ctx, cancel := context.WithTimeout(ctx, 25*time.Second)
	defer cancel()
	client := assemblyClient{key: key, base: "https://api.eu.assemblyai.com/v2", http: &http.Client{CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}}
	text, err := client.transcribe(ctx, audio)
	if errors.Is(ctx.Err(), context.DeadlineExceeded) {
		return nil, huma.Error504GatewayTimeout("Transcription timed out.")
	}
	if err != nil {
		return nil, huma.Error502BadGateway("Transcription failed. Check the server's AssemblyAI configuration or try again later.")
	}
	if text == "" {
		return nil, huma.Error422UnprocessableEntity("No speech detected.")
	}
	return &singleBody[voiceText]{Body: &voiceText{Text: text}}, nil
}

type assemblyClient struct {
	key, base string
	http      *http.Client
}

type assemblyResult struct {
	UploadURL string `json:"upload_url"`
	ID        string `json:"id"`
	Status    string `json:"status"`
	Text      string `json:"text"`
}

var errAssembly = errors.New("invalid transcription response")

func (c assemblyClient) request(ctx context.Context, method, path, mime string, body io.Reader) (assemblyResult, error) {
	var result assemblyResult
	req, err := http.NewRequestWithContext(ctx, method, c.base+path, body)
	if err != nil {
		return result, err
	}
	req.Header.Set("Authorization", c.key)
	if mime != "" {
		req.Header.Set("Content-Type", mime)
	}
	res, err := c.http.Do(req)
	if err != nil {
		return result, err
	}
	defer res.Body.Close()
	if res.StatusCode < 200 || res.StatusCode >= 300 {
		return result, errAssembly
	}
	err = json.NewDecoder(io.LimitReader(res.Body, 1<<20)).Decode(&result)
	return result, err
}

func (c assemblyClient) transcribe(ctx context.Context, audio []byte) (string, error) {
	upload, err := c.request(ctx, http.MethodPost, "/upload", "application/octet-stream", bytes.NewReader(audio))
	if err != nil || upload.UploadURL == "" {
		return "", errAssembly
	}
	body, err := json.Marshal(map[string]any{"audio_url": upload.UploadURL, "speech_models": []string{"assemblyai-stt-3-7"}, "language_detection": true})
	if err != nil {
		return "", err
	}
	job, err := c.request(ctx, http.MethodPost, "/transcript", "application/json", bytes.NewReader(body))
	if err != nil || job.ID == "" {
		return "", errAssembly
	}
	path := "/transcript/" + url.PathEscape(job.ID)
	for {
		switch job.Status {
		case "completed":
			return strings.TrimSpace(job.Text), nil
		case "queued", "processing":
		default:
			return "", errAssembly
		}
		select {
		case <-ctx.Done():
			return "", ctx.Err()
		case <-time.After(time.Second):
		}
		job, err = c.request(ctx, http.MethodGet, path, "", nil)
		if err != nil {
			return "", err
		}
	}
}
