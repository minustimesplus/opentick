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
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"testing"
	"time"

	"code.vikunja.io/api/pkg/config"
	"code.vikunja.io/api/pkg/db"
	"code.vikunja.io/api/pkg/models"
	"code.vikunja.io/api/pkg/modules/auth"

	"github.com/stretchr/testify/assert"
	"github.com/stretchr/testify/require"
)

const (
	hermesTestKey = "hermes-secret-key"
	hermesRequest = `MCP tool 'tasks_create' on UNTRUSTED server 'opentick_write' wants to run. This tool is write-capable.\n\nArguments:\n{\n  \"project\": 1,\n  \"title\": \"Buy milk\"\n}`
)

// fakeHermes answers like the API server of Hermes 1.1.
type fakeHermes struct {
	*httptest.Server
	mu       sync.Mutex
	status   string
	eventsOK bool
	runs     []map[string]string
	answers  []map[string]any
	stopped  int
	deleted  []string
	// The answer in the events, when it is not the usual one.
	output string
}

func newFakeHermes(t *testing.T) *fakeHermes {
	f := &fakeHermes{
		status:   "completed",
		eventsOK: true,
	}
	reply := func(w http.ResponseWriter, body string) {
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(body))
	}
	pending := `[{"kind":"approval","prompt_id":"p1","execution_generation":3,"command":"` + hermesRequest + `"}]`

	mux := http.NewServeMux()
	mux.HandleFunc("GET /v1/capabilities", func(w http.ResponseWriter, _ *http.Request) {
		reply(w, `{"features":{"run_submission":true,"run_events_sse":true,"run_approval_response":true}}`)
	})
	mux.HandleFunc("POST /v1/runs", func(w http.ResponseWriter, r *http.Request) {
		body := map[string]string{}
		assert.NoError(t, json.NewDecoder(r.Body).Decode(&body))
		f.runs = append(f.runs, body)
		w.WriteHeader(http.StatusAccepted)
		reply(w, fmt.Sprintf(`{"run_id":"run_%d","status":"started"}`, len(f.runs)))
	})
	mux.HandleFunc("GET /v1/runs/{id}", func(w http.ResponseWriter, _ *http.Request) {
		controls := "[]"
		if f.status == "waiting_for_approval" {
			controls = pending
		}
		reply(w, fmt.Sprintf(`{"status":%q,"output":"From the status","pending_controls":%s}`, f.status, controls))
	})
	mux.HandleFunc("GET /v1/runs/{id}/events", func(w http.ResponseWriter, _ *http.Request) {
		if !f.eventsOK {
			w.WriteHeader(http.StatusNotFound)
			return
		}
		w.Header().Set("Content-Type", "text/event-stream")
		_, _ = fmt.Fprint(w, ": open\n\n")
		if f.output != "" {
			done, _ := json.Marshal(map[string]string{"event": "run.completed", "output": f.output})
			_, _ = fmt.Fprintf(w, "data: %s\n\n", done)
			return
		}
		for i, e := range []string{
			`{"event":"tool.started","tool":"mcp__opentick_write__tasks_create","preview":"","tool_call_id":"c1"}`,
			`{"event":"approval.request","kind":"approval","prompt_id":"p1","execution_generation":3,"command":"` + hermesRequest + `","choices":["once","deny","session","always"]}`,
			`{"event":"approval.settled","prompt_id":"p1"}`,
			`{"event":"tool.completed","tool":"mcp__opentick_write__tasks_create","error":true,"tool_call_id":"c1","preview":"secret tool result"}`,
			`{"event":"message.interim","text":"internal"}`,
			`{"event":"message.delta","delta":"Not "}`,
			`{"event":"message.delta","delta":"created."}`,
			`{"event":"run.completed","output":"Not created.","runtime":{"provider":"secret-provider"}}`,
		} {
			_, _ = fmt.Fprintf(w, "id: %d\ndata: %s\n\n", i, e)
		}
	})
	mux.HandleFunc("POST /v1/runs/{id}/approval", func(w http.ResponseWriter, r *http.Request) {
		body := map[string]any{}
		assert.NoError(t, json.NewDecoder(r.Body).Decode(&body))
		f.answers = append(f.answers, body)
		reply(w, `{"status":"resolved"}`)
	})
	mux.HandleFunc("POST /v1/runs/{id}/stop", func(w http.ResponseWriter, _ *http.Request) {
		f.stopped++
		reply(w, `{"status":"stopping"}`)
	})
	mux.HandleFunc("GET /api/sessions/{id}/messages", func(w http.ResponseWriter, _ *http.Request) {
		reply(w, `{"data":[
			{"id":1,"role":"user","content":"[Note from OpenTick, not from the user] Tell them."},
			{"id":2,"role":"user","content":"secret summary","display_kind":"hidden"},
			{"id":3,"role":"user","content":"Create a task"},
			{"role":"assistant","content":"Let me see","reasoning":"secret thought","tool_calls":[{"id":"c1"}]},
			{"role":"tool","content":"secret tool result"},
			{"id":6,"role":"assistant","content":"\n\nNot created.","tool_calls":null},
			{"role":"session_meta","content":null}
		]}`)
	})
	mux.HandleFunc("DELETE /api/sessions/{id}", func(w http.ResponseWriter, r *http.Request) {
		f.deleted = append(f.deleted, r.PathValue("id"))
		reply(w, `{"deleted":true}`)
	})

	f.Server = httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		f.mu.Lock()
		defer f.mu.Unlock()
		if r.Header.Get("Authorization") != "Bearer "+hermesTestKey {
			w.WriteHeader(http.StatusUnauthorized)
			return
		}
		mux.ServeHTTP(w, r)
	}))
	t.Cleanup(f.Close)
	return f
}

func (f *fakeHermes) set(status string, eventsOK bool) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.status = status
	f.eventsOK = eventsOK
}

func allowHermes(t *testing.T, hosts ...string) {
	before := config.AgentsHermesHosts.Get()
	config.AgentsHermesHosts.Set(hosts)
	t.Cleanup(func() { config.AgentsHermesHosts.Set(before) })
}

func hermesConfig(url, key string, enabled bool) string {
	return fmt.Sprintf(`{"url":%q,"key":%q,"enabled":%t}`, url, key, enabled)
}

func TestHumaAgentChatConfig(t *testing.T) {
	f := newFakeHermes(t)
	host := strings.TrimPrefix(f.URL, "http://")
	_, port, _ := strings.Cut(host, ":")
	owner := webHandlerTestV2{
		user: &testuser1,
		t:    t,
	}
	const path = "/api/v2/agents/chat/config"

	t.Run("Not offered without allowed hosts", func(t *testing.T) {
		rec, err := owner.serve(http.MethodGet, "/api/v2/agents/config", "")
		require.NoError(t, err)
		assert.Contains(t, rec.Body.String(), `"hermes_available":false`)

		_, err = owner.serve(http.MethodPut, path, hermesConfig(f.URL, hermesTestKey, true))
		assertHandlerErrorCode(t, err, models.ErrCodeHermesHostNotAllowed)
		_, err = owner.serve(http.MethodPost, "/api/v2/agents/chat/runs", `{"message":"Hi"}`)
		assertHandlerErrorCode(t, err, models.ErrCodeAgentNotConfigured)
	})

	// One comma-separated value is what the environment variable gives.
	allowHermes(t, "hermes:8642, "+host)

	t.Run("Only allowed addresses", func(t *testing.T) {
		for _, address := range []string{
			"http://127.0.0.1:1",
			"http://localhost:" + port,
			"http://" + host + "@example.com",
			"http://user:pass@" + host,
			f.URL + "/v1",
			f.URL + "?a=b",
			"ftp://" + host,
			"http://hermes",
		} {
			_, err := owner.serve(http.MethodPut, path, hermesConfig(address, hermesTestKey, true))
			require.Errorf(t, err, "address %s", address)
			assertHandlerErrorCode(t, err, models.ErrCodeHermesHostNotAllowed)
		}
	})
	t.Run("A refused key is not saved", func(t *testing.T) {
		_, err := owner.serve(http.MethodPut, path, hermesConfig(f.URL, "wrong", true))
		assertHandlerErrorCode(t, err, models.ErrCodeHermesUnreachable)
		assert.Contains(t, getHTTPErrorMessage(err), "refused the API key")
		db.AssertMissing(t, "agent_configs", map[string]any{"hermes_key": "wrong"})
	})
	t.Run("Saves and hides the key", func(t *testing.T) {
		rec, err := owner.serve(http.MethodPut, path, hermesConfig(f.URL+"/", hermesTestKey, true))
		require.NoError(t, err)
		assert.Contains(t, rec.Body.String(), `"hermes_key_set":true`)
		assert.Contains(t, rec.Body.String(), `"claude_token_set":true`)
		assert.NotContains(t, rec.Body.String(), hermesTestKey)

		rec, err = owner.serve(http.MethodGet, "/api/v2/agents/config", "")
		require.NoError(t, err)
		assert.Contains(t, rec.Body.String(), `"hermes_enabled":true`)
		assert.NotContains(t, rec.Body.String(), hermesTestKey)
	})
	t.Run("Other agent settings leave it alone", func(t *testing.T) {
		_, err := owner.serve(http.MethodPut, "/api/v2/agents/config", `{"instinct_email":"me@example.com","hermes_url":"http://evil.example.com","hermes_enabled":false}`)
		require.NoError(t, err)
		db.AssertExists(t, "agent_configs", map[string]any{
			"user_id":        1,
			"hermes_url":     f.URL,
			"hermes_key":     hermesTestKey,
			"hermes_enabled": true,
		}, false)
	})
	t.Run("Turning off keeps the key, removing forgets it", func(t *testing.T) {
		_, err := owner.serve(http.MethodPut, path, hermesConfig(f.URL, "", false))
		require.NoError(t, err)
		db.AssertExists(t, "agent_configs", map[string]any{
			"user_id":        1,
			"hermes_key":     hermesTestKey,
			"hermes_enabled": false,
		}, false)
		_, err = owner.serve(http.MethodPost, "/api/v2/agents/chat/runs", `{"message":"Hi"}`)
		assertHandlerErrorCode(t, err, models.ErrCodeAgentNotConfigured)

		rec, err := owner.serve(http.MethodPut, path, hermesConfig("", "", true))
		require.NoError(t, err)
		assert.Contains(t, rec.Body.String(), `"hermes_key_set":false`)
		assert.Contains(t, rec.Body.String(), `"hermes_enabled":false`)
		db.AssertMissing(t, "agent_configs", map[string]any{"hermes_key": hermesTestKey})
	})
}

func TestHumaAgentChat(t *testing.T) {
	f := newFakeHermes(t)
	allowHermes(t, strings.TrimPrefix(f.URL, "http://"))
	owner := webHandlerTestV2{
		user: &testuser1,
		t:    t,
	}
	require.NoError(t, owner.ensureEnv())
	// The other user has their own connection to the same Hermes, so only ownership keeps them out.
	stranger := webHandlerTestV2{
		user: &testuser2,
		t:    t,
		e:    owner.e,
	}
	for _, h := range []*webHandlerTestV2{&owner, &stranger} {
		_, err := h.serve(http.MethodPut, "/api/v2/agents/chat/config", hermesConfig(f.URL, hermesTestKey, true))
		require.NoError(t, err)
	}

	rec, err := owner.serve(http.MethodPost, "/api/v2/agents/chat/runs", `{"message":"  Create a\n task ","timezone":"Asia/Tokyo"}`)
	require.NoError(t, err)
	assert.Equal(t, http.StatusCreated, rec.Code)
	chat := &models.AgentChat{}
	require.NoError(t, json.Unmarshal(rec.Body.Bytes(), chat))
	assert.Equal(t, "Create a task", chat.Title)
	assert.Equal(t, "run_1", chat.RunID)
	assert.True(t, chat.Main)
	require.Len(t, f.runs, 1)
	assert.Equal(t, f.runs[0]["session_id"], chat.SessionID)
	assert.Equal(t, "Create a\n task", f.runs[0]["input"])
	assert.Contains(t, f.runs[0]["instructions"], "Asia/Tokyo")
	assert.Contains(t, f.runs[0]["instructions"], "[[id|title]]")
	session := fmt.Sprintf("/api/v2/agents/chat/sessions/%d", chat.ID)

	t.Run("Events", func(t *testing.T) {
		rec, err := owner.serve(http.MethodGet, "/api/v2/agents/chat/runs/run_1/events", "")
		require.NoError(t, err)
		assert.Equal(t, "text/event-stream", rec.Header().Get("Content-Type"))
		body := rec.Body.String()
		assert.NotContains(t, body, "secret")
		assert.NotContains(t, body, "internal")
		events := []string{}
		for _, line := range strings.Split(body, "\n") {
			if data, ok := strings.CutPrefix(line, "data: "); ok {
				events = append(events, data)
			}
		}
		require.Len(t, events, 7)
		for i, want := range []string{
			`{"type":"tool","id":"c1","tool":"tasks_create","state":"started"}`,
			`{"type":"approval","id":"p1","tool":"tasks_create","arguments":{"project":1,"title":"Buy milk"}}`,
			`{"type":"approval_settled","id":"p1"}`,
			`{"type":"tool","id":"c1","tool":"tasks_create","state":"failed"}`,
			`{"type":"text","text":"Not "}`,
			`{"type":"text","text":"created."}`,
			`{"type":"done","text":"Not created."}`,
		} {
			assert.JSONEq(t, want, events[i])
		}
	})
	t.Run("Expired events fall back to the result", func(t *testing.T) {
		f.set("completed", false)
		rec, err := owner.serve(http.MethodGet, "/api/v2/agents/chat/runs/run_1/events", "")
		require.NoError(t, err)
		assert.Contains(t, rec.Body.String(), `{"type":"done","text":"From the status"}`)

		f.set("waiting_for_approval", false)
		rec, err = owner.serve(http.MethodGet, "/api/v2/agents/chat/runs/run_1/events", "")
		require.NoError(t, err)
		assert.Contains(t, rec.Body.String(), `"type":"approval"`)
		assert.NotContains(t, rec.Body.String(), `"type":"done"`)
		f.set("completed", true)
	})
	t.Run("Approval is once or deny", func(t *testing.T) {
		f.set("waiting_for_approval", true)
		defer f.set("completed", true)
		const path = "/api/v2/agents/chat/runs/run_1/approval"
		_, err := stranger.serve(http.MethodPost, path, `{"id":"p1","approve":true}`)
		assertHandlerErrorCode(t, err, models.ErrCodeAgentChatDoesNotExist)
		_, err = owner.serve(http.MethodPost, path, `{"id":"other","approve":true}`)
		assertHandlerErrorCode(t, err, models.ErrCodeAgentApprovalGone)
		_, err = owner.serve(http.MethodPost, path, `{"id":"p1","approve":true,"choice":"always"}`)
		require.Error(t, err)
		require.Empty(t, f.answers)

		for i, approve := range []bool{true, false} {
			rec, err := owner.serve(http.MethodPost, path, fmt.Sprintf(`{"id":"p1","approve":%t}`, approve))
			require.NoError(t, err)
			assert.Equal(t, http.StatusNoContent, rec.Code)
			require.Len(t, f.answers, i+1)
			assert.Equal(t, map[string]any{
				"request_id":           "p1",
				"execution_generation": float64(3),
				"choice":               []string{"once", "deny"}[i],
			}, f.answers[i])
		}
	})
	t.Run("One message at a time", func(t *testing.T) {
		body := fmt.Sprintf(`{"message":"And now?","session_id":%d}`, chat.ID)
		f.set("running", true)
		_, err := owner.serve(http.MethodPost, "/api/v2/agents/chat/runs", body)
		assertHandlerErrorCode(t, err, models.ErrCodeAgentChatBusy)
		f.set("completed", true)

		_, err = stranger.serve(http.MethodPost, "/api/v2/agents/chat/runs", body)
		assertHandlerErrorCode(t, err, models.ErrCodeAgentChatDoesNotExist)
		require.Len(t, f.runs, 1)

		rec, err := owner.serve(http.MethodPost, "/api/v2/agents/chat/runs", body)
		require.NoError(t, err)
		assert.Contains(t, rec.Body.String(), `"run_id":"run_2"`)
		assert.Contains(t, rec.Body.String(), `"title":"Create a task"`)
		require.Len(t, f.runs, 2)
		assert.Equal(t, f.runs[0]["session_id"], f.runs[1]["session_id"])
	})
	t.Run("Without a conversation the lasting one goes on", func(t *testing.T) {
		rec, err := owner.serve(http.MethodPost, "/api/v2/agents/chat/runs", `{"message":"Still there?"}`)
		require.NoError(t, err)
		again := &models.AgentChat{}
		require.NoError(t, json.Unmarshal(rec.Body.Bytes(), again))
		assert.Equal(t, chat.ID, again.ID)
		assert.Equal(t, f.runs[0]["session_id"], f.runs[2]["session_id"])

		rec, err = stranger.serve(http.MethodPost, "/api/v2/agents/chat/runs", `{"message":"Mine"}`)
		require.NoError(t, err)
		theirs := &models.AgentChat{}
		require.NoError(t, json.Unmarshal(rec.Body.Bytes(), theirs))
		assert.NotEqual(t, chat.ID, theirs.ID)
		assert.NotEqual(t, f.runs[0]["session_id"], f.runs[3]["session_id"])
		_, err = stranger.serve(http.MethodDelete, fmt.Sprintf("/api/v2/agents/chat/sessions/%d", theirs.ID), "")
		require.NoError(t, err)
		f.deleted = nil
	})
	t.Run("Empty message", func(t *testing.T) {
		_, err := owner.serve(http.MethodPost, "/api/v2/agents/chat/runs", `{"message":"  "}`)
		require.Error(t, err)
		assert.Equal(t, http.StatusUnprocessableEntity, getHTTPErrorCode(err))
	})
	t.Run("Conversations", func(t *testing.T) {
		rec, err := owner.serve(http.MethodGet, "/api/v2/agents/chat/sessions", "")
		require.NoError(t, err)
		assert.Contains(t, rec.Body.String(), `"title":"Create a task"`)
		rec, err = owner.serve(http.MethodGet, session, "")
		require.NoError(t, err)
		assert.Contains(t, rec.Body.String(), `"messages":[{"id":3,"role":"user","text":"Create a task"},{"id":6,"role":"assistant","text":"Not created."}]`)
		assert.Contains(t, rec.Body.String(), `"running":false`)
		assert.NotContains(t, rec.Body.String(), "secret")
	})
	t.Run("Someone else's look like missing ones", func(t *testing.T) {
		rec, err := stranger.serve(http.MethodGet, "/api/v2/agents/chat/sessions", "")
		require.NoError(t, err)
		assert.Contains(t, rec.Body.String(), `"items":[]`)
		for _, r := range [][2]string{
			{http.MethodGet, session},
			{http.MethodDelete, session},
			{http.MethodGet, "/api/v2/agents/chat/runs/run_3/events"},
			{http.MethodPost, "/api/v2/agents/chat/runs/run_3/stop"},
		} {
			_, err := stranger.serve(r[0], r[1], "")
			require.Errorf(t, err, "%s %s", r[0], r[1])
			assertHandlerErrorCode(t, err, models.ErrCodeAgentChatDoesNotExist)
		}
		assert.Zero(t, f.stopped)
		assert.Empty(t, f.deleted)
	})
	t.Run("Link shares are refused", func(t *testing.T) {
		token, err := auth.NewLinkShareJWTAuthtoken(&models.LinkSharing{
			ID:          1,
			Hash:        "test",
			ProjectID:   1,
			Permission:  models.PermissionRead,
			SharingType: models.SharingTypeWithoutPassword,
			SharedByID:  1,
		})
		require.NoError(t, err)
		for _, r := range [][3]string{
			{http.MethodPut, "/api/v2/agents/chat/config", hermesConfig(f.URL, hermesTestKey, true)},
			{http.MethodPost, "/api/v2/agents/chat/runs", `{"message":"Hi"}`},
			{http.MethodGet, session, ""},
			{http.MethodGet, "/api/v2/agents/chat/sessions", ""},
		} {
			rec := humaRequest(t, owner.e, r[0], r[1], r[2], token, "")
			assert.GreaterOrEqualf(t, rec.Code, 400, "%s %s", r[0], r[1])
			assert.Lessf(t, rec.Code, 500, "%s %s", r[0], r[1])
		}
	})
	t.Run("Stop", func(t *testing.T) {
		_, err := owner.serve(http.MethodPost, "/api/v2/agents/chat/runs/run_3/stop", "")
		require.NoError(t, err)
		assert.Equal(t, 1, f.stopped)
	})
	t.Run("Delete", func(t *testing.T) {
		rec, err := owner.serve(http.MethodDelete, session, "")
		require.NoError(t, err)
		assert.Equal(t, http.StatusNoContent, rec.Code)
		assert.Equal(t, []string{f.runs[0]["session_id"]}, f.deleted)
		db.AssertMissing(t, "agent_chats", map[string]any{"id": chat.ID})
	})
}

func TestWatchAgentMail(t *testing.T) {
	f := newFakeHermes(t)
	allowHermes(t, strings.TrimPrefix(f.URL, "http://"))
	owner := webHandlerTestV2{
		user: &testuser1,
		t:    t,
	}
	require.NoError(t, owner.ensureEnv())
	connect := func(watch string) {
		_, err := owner.serve(http.MethodPut, "/api/v2/agents/chat/config", fmt.Sprintf(`{"url":%q,"key":%q,"enabled":true%s}`, f.URL, hermesTestKey, watch))
		require.NoError(t, err)
	}
	chats := func() []*models.AgentChat {
		rec, err := owner.serve(http.MethodGet, "/api/v2/agents/chat/sessions", "")
		require.NoError(t, err)
		var list struct {
			Items []*models.AgentChat `json:"items"`
		}
		require.NoError(t, json.Unmarshal(rec.Body.Bytes(), &list))
		return list.Items
	}

	connect("")
	models.WatchAgentMail(time.Now())
	require.Empty(t, f.runs, "off until turned on")

	connect(`,"watch_mail":true`)
	connect("") // leaves it on

	f.output = "Sorry, I could not look."
	models.WatchAgentMail(time.Now())
	require.Len(t, f.runs, 1)
	assert.Empty(t, chats())

	f.output = "```json\n" + `{"messages":[{"text":"Mara asks about lunch. Shall I draft a reply?"},{"text":" "},{"text":"The rent is due."}]}` + "\n```"
	now := time.Now()
	models.WatchAgentMail(now)
	require.Len(t, f.runs, 3)
	assert.Equal(t, []string{f.runs[0]["session_id"], f.runs[1]["session_id"]}, f.deleted, "the looks leave nothing behind")
	assert.True(t, strings.HasPrefix(f.runs[2]["input"], "[Note from OpenTick, not from the user]"))
	assert.Contains(t, f.runs[2]["input"], "Shall I draft a reply?\n\nThe rent is due.")
	list := chats()
	require.Len(t, list, 1)
	assert.True(t, list[0].Main)
	assert.True(t, list[0].Unread)
	assert.Equal(t, "run_3", list[0].RunID)
	assert.Equal(t, f.runs[2]["session_id"], list[0].SessionID)

	f.output = `{"messages":[]}`
	models.WatchAgentMail(now.Add(time.Hour))
	require.Len(t, f.runs, 4)
	assert.Contains(t, f.runs[3]["input"], fmt.Sprintf("after:%d", now.Unix()))

	f.set("waiting_for_approval", true)
	models.WatchAgentMail(now.Add(2 * time.Hour))
	require.Len(t, f.runs, 4, "does not push aside an answer the user has to approve")
	f.set("completed", true)

	_, err := owner.serve(http.MethodGet, fmt.Sprintf("/api/v2/agents/chat/sessions/%d", list[0].ID), "")
	require.NoError(t, err)
	assert.False(t, chats()[0].Unread)

	_, err = owner.serve(http.MethodPost, "/api/v2/agents/chat/runs", `{"message":"Yes"}`)
	require.NoError(t, err)
	assert.Equal(t, list[0].SessionID, f.runs[4]["session_id"], "the answer goes to the same conversation")
}
