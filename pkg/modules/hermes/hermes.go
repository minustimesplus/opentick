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

// Package hermes talks to the API server of a Hermes agent. It only connects to
// the hosts the operator listed in agents.hermeshosts.
package hermes

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"regexp"
	"strings"
	"time"

	"code.vikunja.io/api/pkg/config"
)

const (
	// Below the 15 seconds the desktop app waits for an answer.
	requestTimeout = 10 * time.Second
	// Hermes sends a keepalive every 10 seconds, so this much silence means the connection is dead.
	streamSilence = 45 * time.Second
	maxBody       = 10 << 20
)

var (
	// ErrHostNotAllowed means the address is not in agents.hermeshosts.
	ErrHostNotAllowed = errors.New("hermes: host is not allowed")
	// ErrUnauthorized means Hermes refused the key.
	ErrUnauthorized = errors.New("hermes: key refused")
	// ErrNotFound means Hermes does not know the run or session (anymore).
	ErrNotFound = errors.New("hermes: not found")
	// ErrConflict means the run is no longer in a state that allows the request.
	ErrConflict = errors.New("hermes: conflict")
)

// Status of a run. Everything else counts as still working.
const (
	StatusCompleted   = "completed"
	StatusFailed      = "failed"
	StatusCancelled   = "cancelled"
	StatusInterrupted = "interrupted"
)

// EventType is the kind of a ChatEvent.
type EventType string

// The events OpenTick passes on. Everything else Hermes sends is dropped.
const (
	EventText            EventType = "text"
	EventTool            EventType = "tool"
	EventApproval        EventType = "approval"
	EventApprovalSettled EventType = "approval_settled"
	EventDone            EventType = "done"
	EventStopped         EventType = "stopped"
	EventError           EventType = "error"
)

// ChatEvent is one step of an answer.
type ChatEvent struct {
	Type EventType `json:"type" enum:"text,tool,approval,approval_settled,done,stopped,error" doc:"text adds to the answer, tool reports a step, approval asks the user to allow a change, and done, stopped and error end the answer."`
	Text string    `json:"text,omitempty" doc:"For text: what to append. For done: the whole answer, which replaces the text so far."`
	ID   string    `json:"id,omitempty" doc:"The tool call or approval this is about."`
	Tool string    `json:"tool,omitempty" doc:"The name of the tool, without the prefix of the server it belongs to."`
	// State is only set on tool events.
	State     string          `json:"state,omitempty" enum:"started,done,failed" doc:"For tool: how far the step is."`
	Arguments json.RawMessage `json:"arguments,omitempty" doc:"For approval: what the tool would be called with."`
	Detail    string          `json:"detail,omitempty" doc:"For approval: the request in Hermes' words, when it could not be split into tool and arguments."`
}

// Final reports whether the answer ends with this event.
func (e ChatEvent) Final() bool {
	return e.Type == EventDone || e.Type == EventStopped || e.Type == EventError
}

// ChatMessage is one message of a past conversation.
type ChatMessage struct {
	ID   int64  `json:"id" doc:"The id of the message in the agent. It can change when the agent compresses a long conversation. 0 for one only OpenTick knows."`
	Role string `json:"role" enum:"user,assistant" doc:"Who wrote it."`
	Text string `json:"text" doc:"What was written. Tasks appear as [[id|title]]."`
}

// Control is a question Hermes waits on.
type Control struct {
	Kind       string `json:"kind"`
	PromptID   string `json:"prompt_id"`
	Generation int64  `json:"execution_generation"`
	Command    string `json:"command"`
}

// Run is the state of one answer.
type Run struct {
	Status   string    `json:"status"`
	Output   string    `json:"output"`
	Controls []Control `json:"pending_controls"`
}

// Finished reports whether nothing more will happen in the run.
func (r *Run) Finished() bool {
	switch r.Status {
	case StatusCompleted, StatusFailed, StatusCancelled, StatusInterrupted:
		return true
	}
	return false
}

// Client talks to one Hermes agent.
type Client struct {
	base string
	key  string
}

// The key must never follow a redirect or go through a proxy to a host nobody allowed.
var httpClient = &http.Client{
	Transport: &http.Transport{
		MaxIdleConnsPerHost: 4,
		IdleConnTimeout:     time.Minute,
	},
	CheckRedirect: func(*http.Request, []*http.Request) error {
		return http.ErrUseLastResponse
	},
}

func allowedHosts() map[string]bool {
	hosts := map[string]bool{}
	for _, entry := range config.AgentsHermesHosts.GetStringSlice() {
		for _, host := range strings.Split(entry, ",") {
			if host = strings.ToLower(strings.TrimSpace(host)); host != "" {
				hosts[host] = true
			}
		}
	}
	return hosts
}

// Available reports whether the operator allows connecting to any Hermes agent.
func Available() bool {
	return len(allowedHosts()) > 0
}

// NormalizeURL checks an address against agents.hermeshosts and returns it without a trailing slash.
func NormalizeURL(raw string) (string, error) {
	raw = strings.TrimSpace(raw)
	if !strings.Contains(raw, "://") {
		raw = "http://" + raw
	}
	u, err := url.Parse(raw)
	if err != nil || (u.Scheme != "http" && u.Scheme != "https") || u.Hostname() == "" ||
		u.User != nil || u.RawQuery != "" || u.Fragment != "" || strings.Trim(u.Path, "/") != "" {
		return "", ErrHostNotAllowed
	}
	host := strings.ToLower(u.Host)
	if u.Port() == "" {
		host = strings.TrimSuffix(host, ":") + map[string]string{
			"http":  ":80",
			"https": ":443",
		}[u.Scheme]
	}
	if !allowedHosts()[host] {
		return "", ErrHostNotAllowed
	}
	return u.Scheme + "://" + host, nil
}

// New returns a client for an allowed address.
func New(rawURL, key string) (*Client, error) {
	base, err := NormalizeURL(rawURL)
	if err != nil {
		return nil, err
	}
	return &Client{
		base: base,
		key:  key,
	}, nil
}

func (c *Client) do(ctx context.Context, method, path string, body any) (*http.Response, error) {
	var reader io.Reader
	if body != nil {
		data, err := json.Marshal(body)
		if err != nil {
			return nil, fmt.Errorf("hermes: encoding the request: %w", err)
		}
		reader = bytes.NewReader(data)
	}
	req, err := http.NewRequestWithContext(ctx, method, c.base+path, reader)
	if err != nil {
		return nil, fmt.Errorf("hermes: building the request: %w", err)
	}
	req.Header.Set("Authorization", "Bearer "+c.key)
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	res, err := httpClient.Do(req)
	if err != nil {
		return nil, fmt.Errorf("hermes: %w", err)
	}
	if res.StatusCode < 300 {
		return res, nil
	}
	defer res.Body.Close()
	switch res.StatusCode {
	case http.StatusUnauthorized, http.StatusForbidden:
		return nil, ErrUnauthorized
	case http.StatusNotFound:
		return nil, ErrNotFound
	case http.StatusConflict:
		return nil, ErrConflict
	}
	return nil, fmt.Errorf("hermes: unexpected status %d", res.StatusCode)
}

func (c *Client) call(ctx context.Context, method, path string, body, into any) error {
	ctx, cancel := context.WithTimeout(ctx, requestTimeout)
	defer cancel()
	res, err := c.do(ctx, method, path, body)
	if err != nil {
		return err
	}
	defer res.Body.Close()
	if into == nil {
		return nil
	}
	if err := json.NewDecoder(io.LimitReader(res.Body, maxBody)).Decode(into); err != nil {
		return fmt.Errorf("hermes: reading the answer: %w", err)
	}
	return nil
}

func runPath(runID string) string {
	return "/v1/runs/" + url.PathEscape(runID)
}

func sessionPath(sessionID string) string {
	return "/api/sessions/" + url.PathEscape(sessionID)
}

// Check makes sure a Hermes agent with everything the chat needs answers, and accepts the key.
func (c *Client) Check(ctx context.Context) error {
	var got struct {
		Features struct {
			Runs     bool `json:"run_submission"`
			Events   bool `json:"run_events_sse"`
			Approval bool `json:"run_approval_response"`
		} `json:"features"`
	}
	if err := c.call(ctx, http.MethodGet, "/v1/capabilities", nil, &got); err != nil {
		return err
	}
	if !got.Features.Runs || !got.Features.Events || !got.Features.Approval {
		return errors.New("hermes: runs, events or approvals are not supported")
	}
	return nil
}

// Start sends a message and returns the id of the run answering it.
func (c *Client) Start(ctx context.Context, sessionID, input, instructions string) (string, error) {
	var got struct {
		RunID string `json:"run_id"`
	}
	err := c.call(ctx, http.MethodPost, "/v1/runs", map[string]string{
		"input":        input,
		"session_id":   sessionID,
		"instructions": instructions,
	}, &got)
	if err == nil && got.RunID == "" {
		err = errors.New("hermes: no run id in the answer")
	}
	return got.RunID, err
}

// Run returns the state of a run.
func (c *Client) Run(ctx context.Context, runID string) (*Run, error) {
	run := &Run{}
	if err := c.call(ctx, http.MethodGet, runPath(runID), nil, run); err != nil {
		return nil, err
	}
	return run, nil
}

// Answer allows or denies one waiting tool call. Hermes also knows "session" and
// "always", which would skip later questions; OpenTick never sends those.
func (c *Client) Answer(ctx context.Context, runID, promptID string, approve bool) error {
	run, err := c.Run(ctx, runID)
	if err != nil {
		return err
	}
	for _, control := range run.Controls {
		if control.Kind != "approval" || control.PromptID != promptID {
			continue
		}
		choice := "deny"
		if approve {
			choice = "once"
		}
		return c.call(ctx, http.MethodPost, runPath(runID)+"/approval", map[string]any{
			"request_id":           control.PromptID,
			"execution_generation": control.Generation,
			"choice":               choice,
		}, nil)
	}
	return ErrConflict
}

// Stop interrupts a run.
func (c *Client) Stop(ctx context.Context, runID string) error {
	return c.call(ctx, http.MethodPost, runPath(runID)+"/stop", struct{}{}, nil)
}

// Ask has Hermes answer one message with nobody there to approve a change, so those
// are denied. The session is deleted afterwards.
func (c *Client) Ask(ctx context.Context, sessionID, input, instructions string) (string, error) {
	runID, err := c.Start(ctx, sessionID, input, instructions)
	if err != nil {
		return "", err
	}
	// Also when ctx is what ended the run.
	cleanup := context.WithoutCancel(ctx)
	defer func() { _ = c.DeleteSession(cleanup, sessionID) }()

	var last ChatEvent
	err = c.Stream(ctx, runID, func(e ChatEvent) {
		if e.Type == EventApproval {
			// One that cannot be denied expires in Hermes.
			_ = c.Answer(ctx, runID, e.ID, false)
		}
		last = e
	})
	if err != nil {
		_ = c.Stop(cleanup, runID)
		return "", err
	}
	if last.Type != EventDone {
		return "", fmt.Errorf("hermes: the run ended with %s", last.Type)
	}
	return last.Text, nil
}

// NotePrefix marks messages OpenTick writes to the agent itself. Messages leaves them out.
const NotePrefix = "[Note from OpenTick, not from the user]"

// Messages returns what was said in a session, without tool calls and their results.
// Hermes compresses long sessions; what it archived then is included.
func (c *Client) Messages(ctx context.Context, sessionID string) ([]ChatMessage, error) {
	var got struct {
		Data []struct {
			ID        int64             `json:"id"`
			Role      string            `json:"role"`
			Content   any               `json:"content"`
			Display   string            `json:"display_kind"`
			ToolCalls []json.RawMessage `json:"tool_calls"`
		} `json:"data"`
	}
	if err := c.call(ctx, http.MethodGet, sessionPath(sessionID)+"/messages?inline_images=false&include_compacted=true", nil, &got); err != nil {
		return nil, err
	}
	messages := []ChatMessage{}
	for _, m := range got.Data {
		text, _ := m.Content.(string)
		if (m.Role != "user" && m.Role != "assistant") || len(m.ToolCalls) > 0 || strings.TrimSpace(text) == "" ||
			m.Display == "hidden" || strings.HasPrefix(text, NotePrefix) {
			continue
		}
		messages = append(messages, ChatMessage{
			ID:   m.ID,
			Role: m.Role,
			Text: strings.TrimSpace(text),
		})
	}
	return messages, nil
}

// DeleteSession deletes a session with its messages.
func (c *Client) DeleteSession(ctx context.Context, sessionID string) error {
	return c.call(ctx, http.MethodDelete, sessionPath(sessionID), nil, nil)
}

type rawEvent struct {
	Event      string `json:"event"`
	Delta      string `json:"delta"`
	Tool       string `json:"tool"`
	ToolCallID string `json:"tool_call_id"`
	Error      any    `json:"error"`
	Output     string `json:"output"`
	Kind       string `json:"kind"`
	PromptID   string `json:"prompt_id"`
	Command    string `json:"command"`
}

var approvalCommand = regexp.MustCompile(`^MCP tool '([A-Za-z0-9_-]+)' on [^\n]*\n\nArguments:\n`)

func approvalEvent(promptID, command string) ChatEvent {
	e := ChatEvent{
		Type: EventApproval,
		ID:   promptID,
	}
	if m := approvalCommand.FindStringSubmatchIndex(command); m != nil {
		// Only a complete object counts: with anything cut off, the user has to see the original.
		arguments := map[string]json.RawMessage{}
		if json.Unmarshal([]byte(command[m[1]:]), &arguments) == nil {
			e.Tool = command[m[2]:m[3]]
			e.Arguments = json.RawMessage(command[m[1]:])
			return e
		}
	}
	e.Detail = command
	return e
}

// MCP tools are named mcp__<server>__<tool>.
func toolName(name string) string {
	if rest, ok := strings.CutPrefix(name, "mcp__"); ok {
		if _, tool, ok := strings.Cut(rest, "__"); ok {
			return tool
		}
	}
	return name
}

func translate(raw *rawEvent) (e ChatEvent, ok bool) {
	switch raw.Event {
	case "message.delta":
		return ChatEvent{
			Type: EventText,
			Text: raw.Delta,
		}, raw.Delta != ""
	case "tool.started", "tool.completed":
		e = ChatEvent{
			Type:  EventTool,
			ID:    raw.ToolCallID,
			Tool:  toolName(raw.Tool),
			State: "started",
		}
		if raw.Event == "tool.completed" {
			e.State = "done"
			if raw.Error != nil && raw.Error != false && raw.Error != "" {
				e.State = "failed"
			}
		}
		return e, true
	case "approval.request":
		return approvalEvent(raw.PromptID, raw.Command), raw.PromptID != ""
	case "approval.settled":
		return ChatEvent{
			Type: EventApprovalSettled,
			ID:   raw.PromptID,
		}, true
	case "run.completed":
		return ChatEvent{
			Type: EventDone,
			Text: strings.TrimSpace(raw.Output),
		}, true
	case "run.cancelled":
		return ChatEvent{Type: EventStopped}, true
	case "run.failed", "run.interrupted":
		// Hermes' own message can name providers, paths and accounts, so it stays out.
		return ChatEvent{Type: EventError}, true
	}
	return ChatEvent{}, false
}

// Stream passes on what happens in a run until it ends, from the start of the
// run even when it is joined later. It returns nil only after a final event.
func (c *Client) Stream(ctx context.Context, runID string, emit func(ChatEvent)) error {
	err := c.follow(ctx, runID, emit)
	if err == nil || ctx.Err() != nil {
		return err
	}
	// Hermes drops the events of a run after a few minutes; its result stays longer.
	run, statusErr := c.Run(ctx, runID)
	if statusErr != nil {
		return statusErr
	}
	switch run.Status {
	case StatusCompleted:
		emit(ChatEvent{
			Type: EventDone,
			Text: strings.TrimSpace(run.Output),
		})
	case StatusCancelled:
		emit(ChatEvent{Type: EventStopped})
	case StatusFailed, StatusInterrupted:
		emit(ChatEvent{Type: EventError})
	default:
		for _, control := range run.Controls {
			if control.Kind == "approval" {
				emit(approvalEvent(control.PromptID, control.Command))
			}
		}
		return err
	}
	return nil
}

func (c *Client) follow(ctx context.Context, runID string, emit func(ChatEvent)) error {
	ctx, cancel := context.WithCancel(ctx)
	defer cancel()
	watchdog := time.AfterFunc(streamSilence, cancel)
	defer watchdog.Stop()

	res, err := c.do(ctx, http.MethodGet, runPath(runID)+"/events", nil)
	if err != nil {
		return err
	}
	defer res.Body.Close()

	lines := bufio.NewScanner(res.Body)
	lines.Buffer(make([]byte, 0, 64<<10), maxBody)
	for lines.Scan() {
		watchdog.Reset(streamSilence)
		data, ok := bytes.CutPrefix(lines.Bytes(), []byte("data:"))
		if !ok {
			continue
		}
		raw := &rawEvent{}
		if err := json.Unmarshal(data, raw); err != nil {
			return fmt.Errorf("hermes: reading an event: %w", err)
		}
		e, ok := translate(raw)
		if !ok {
			continue
		}
		emit(e)
		if e.Final() {
			return nil
		}
	}
	if err := lines.Err(); err != nil {
		return fmt.Errorf("hermes: reading the events: %w", err)
	}
	return io.ErrUnexpectedEOF
}
