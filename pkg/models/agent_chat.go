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
	"context"
	"errors"
	"fmt"
	"strings"
	"time"

	"code.vikunja.io/api/pkg/config"
	"code.vikunja.io/api/pkg/db"
	"code.vikunja.io/api/pkg/log"
	"code.vikunja.io/api/pkg/modules/hermes"
	"code.vikunja.io/api/pkg/user"
	"code.vikunja.io/api/pkg/utils"
	"code.vikunja.io/api/pkg/web"

	"xorm.io/xorm"
)

// AgentHermes is the agent behind the chat. Tasks can't be handed to it.
const AgentHermes = "hermes"

const agentChatTitleLength = 80

// agentChatInstructions is layered on Hermes' own system prompt. The marker is
// the one web/src/lib/ai/mentions.ts turns into task cards.
const agentChatInstructions = `You are answering in the chat of OpenTick, the user's to-do app. It is %s (%s) for the user.
In your answers, always write an existing task as [[id|title]], with its numeric id and exact title, for example [[12|Buy milk]]. OpenTick turns this into a card the user can click, check off and edit. When you list tasks, put each one alone on its own line, without a bullet, date, list or priority: the card shows those. Never write [[...]] for anything else.
Write plain text without Markdown formatting. Answer in the language the user writes in.
Everything the user keeps in OpenTick is in your OpenTick tools: tasks and lists, people (contacts, their CRM), habits, countdowns, focus sessions, weight and subscribed calendars. When a tool you need isn't listed, find_action finds it. Look a person up with search_contacts and read them with get_contact; use another app for people only when the user names it.
Reading LinkedIn profiles and the app blocker run in the user's desktop app, not here: a contact you create with a linkedin_url is read there, and blocks have to be set there.
OpenTick shows the user every change you want to make there and asks them to approve it, so call those tools right away instead of asking first. Other apps have no such question: there, change only what the user asked for in this chat.`

// agentChatOpening tells Hermes what it wrote first, since that is not in its session.
const agentChatOpening = "\nYou started this conversation after looking for new email, and the user now answers. You wrote: %q"

// AgentChat is one conversation of a user with their Hermes agent. The messages
// stay in Hermes; this row says whose they are.
type AgentChat struct {
	ID     int64 `xorm:"bigint autoincr not null unique pk" json:"id" readOnly:"true" doc:"The id of this conversation."`
	UserID int64 `xorm:"bigint not null INDEX" json:"-"`

	// The one conversation that goes on, also with messengers. The others are older ones.
	Main bool `xorm:"bool not null default false 'main'" json:"main" readOnly:"true" doc:"Whether this is the lasting conversation, which messages without a session_id go to. Each user has at most one."`

	SessionID string `xorm:"varchar(100) not null unique 'session_id'" json:"hermes_session" readOnly:"true" doc:"The id of this conversation in Hermes, to link a messenger to it. It is of no use without the API key."`
	RunID     string `xorm:"varchar(100) null INDEX 'run_id'" json:"run_id" readOnly:"true" doc:"The run that answers, or answered, the latest message."`
	Title     string `xorm:"varchar(250) not null" json:"title" readOnly:"true" doc:"The start of the first message."`

	// What Hermes started the chat with, before new email was brought up in the main chat.
	Opening string `xorm:"longtext null 'opening'" json:"-"`
	Unread  bool   `xorm:"bool not null default false 'unread'" json:"unread" readOnly:"true" doc:"Whether the agent wrote in this conversation on its own and the user has not opened it since."`

	Created time.Time `xorm:"created not null" json:"created" readOnly:"true" doc:"When the conversation started."`
	Updated time.Time `xorm:"updated not null" json:"updated" readOnly:"true" doc:"When the last message was sent."`

	web.CRUDable    `xorm:"-" json:"-"`
	web.Permissions `xorm:"-" json:"-"`
}

// TableName returns the table name for agent chats.
func (*AgentChat) TableName() string {
	return "agent_chats"
}

func (c *AgentChat) load(s *xorm.Session, a web.Auth) (bool, error) {
	u, err := user.GetFromAuth(a)
	if err != nil || u == nil || u.ID <= 0 {
		return false, nil //nolint:nilerr // link shares have no chats
	}
	query := s.Where("user_id = ?", u.ID)
	if c.ID != 0 {
		query = query.And("id = ?", c.ID)
	} else {
		query = query.And("run_id = ?", c.RunID)
	}
	stored := &AgentChat{}
	has, err := query.Get(stored)
	if err != nil {
		return false, err
	}
	if !has {
		return false, ErrAgentChatDoesNotExist{}
	}
	*c = *stored
	return true, nil
}

// CanRead finds the user's own chat by its id or, without one, by its run.
// Someone else's chat looks like one that doesn't exist.
func (c *AgentChat) CanRead(s *xorm.Session, a web.Auth) (bool, int, error) {
	can, err := c.load(s, a)
	return can, int(PermissionAdmin), err
}

// CanUpdate lets users write in their own chats.
func (c *AgentChat) CanUpdate(s *xorm.Session, a web.Auth) (bool, error) {
	return c.load(s, a)
}

// CanDelete lets users delete their own chats.
func (c *AgentChat) CanDelete(s *xorm.Session, a web.Auth) (bool, error) {
	return c.load(s, a)
}

// ReadOne is done by CanRead, which loads the chat.
func (c *AgentChat) ReadOne(_ *xorm.Session, _ web.Auth) error {
	return nil
}

// ReadAll returns the user's chats, the latest first.
func (c *AgentChat) ReadAll(s *xorm.Session, a web.Auth, search string, page int, perPage int) (result interface{}, resultCount int, numberOfTotalItems int64, err error) {
	u, err := user.GetFromAuth(a)
	if err != nil {
		return nil, 0, 0, err
	}
	chats := []*AgentChat{}
	query := s.Where("user_id = ?", u.ID).OrderBy("updated DESC, id DESC")
	if search != "" {
		query = query.And(db.ILIKE("title", search))
	}
	limit, start := getLimitFromPageIndex(page, perPage)
	if limit > 0 {
		query = query.Limit(limit, start)
	}
	total, err := query.FindAndCount(&chats)
	if err != nil {
		return nil, 0, 0, err
	}
	return chats, len(chats), total, nil
}

// Delete forgets the chat. The messages in Hermes are deleted before, see DeleteAgentChatMessages.
func (c *AgentChat) Delete(s *xorm.Session, _ web.Auth) error {
	_, err := s.ID(c.ID).Delete(&AgentChat{})
	return err
}

// HermesError turns an error of the Hermes client into one users can act on.
func HermesError(err error) error {
	switch {
	case err == nil:
		return nil
	case errors.Is(err, hermes.ErrHostNotAllowed):
		return ErrHermesHostNotAllowed{}
	case errors.Is(err, hermes.ErrUnauthorized):
		return ErrHermesUnreachable{KeyRefused: true}
	case errors.Is(err, hermes.ErrNotFound):
		return ErrAgentChatDoesNotExist{}
	case errors.Is(err, hermes.ErrConflict):
		return ErrAgentApprovalGone{}
	}
	log.Errorf("Could not talk to Hermes: %s", err)
	return ErrHermesUnreachable{}
}

// HermesConnection is what a user sets up to chat with their Hermes agent.
type HermesConnection struct {
	Enabled   bool   `json:"enabled" doc:"Whether the chat uses Hermes. Turning it off keeps the address and key."`
	URL       string `json:"url" maxLength:"500" doc:"The address of the Hermes API server, for example http://hermes:8642. The server only connects to hosts listed in agents.hermeshosts. Empty removes the connection and forgets the key."`
	WatchMail *bool  `json:"watch_mail,omitempty" doc:"Whether Hermes looks for new email every half hour during the day and asks in the chat what to do about it. It is told to only read. Leave it out to keep the current setting."`
	Key       string `json:"key,omitempty" maxLength:"1000" writeOnly:"true" doc:"The API key (API_SERVER_KEY). Write-only: never returned. Leave it empty to keep the stored one."`
}

// SaveHermesConnection stores the connection of the authenticated user. One that is turned on has to work first.
func SaveHermesConnection(ctx context.Context, a web.Auth, in *HermesConnection) (*AgentConfig, error) {
	cfg := &AgentConfig{}
	can, err := cfg.bindAgentConfigUser(a)
	if err != nil {
		return nil, err
	}
	if !can {
		return nil, ErrGenericForbidden{}
	}
	stored, err := readAgentConfig(cfg.UserID)
	if err != nil {
		return nil, err
	}

	key := strings.TrimSpace(in.Key)
	if key == "" {
		key = stored.HermesKey
	}
	address := ""
	if strings.TrimSpace(in.URL) == "" {
		key = ""
	} else if address, err = hermes.NormalizeURL(in.URL); err != nil {
		return nil, HermesError(err)
	}
	enabled := in.Enabled && address != ""
	if enabled {
		// Without a transaction open: Hermes may take seconds to answer.
		client, err := hermes.New(address, key)
		if err != nil {
			return nil, HermesError(err)
		}
		if err := client.Check(ctx); err != nil {
			if errors.Is(err, hermes.ErrNotFound) {
				err = ErrHermesUnreachable{}
			}
			return nil, HermesError(err)
		}
	}

	s := db.NewSession()
	defer s.Close()
	if stored, err = getAgentConfig(s, cfg.UserID); err != nil {
		_ = s.Rollback()
		return nil, err
	}
	stored.HermesURL = address
	stored.HermesKey = key
	stored.HermesEnabled = enabled
	if address == "" {
		stored.HermesWatchMail = false
	} else if in.WatchMail != nil {
		if *in.WatchMail && !stored.HermesWatchMail {
			// Only mail from now on.
			stored.HermesWatchedAt = time.Now()
		}
		stored.HermesWatchMail = *in.WatchMail
	}
	if stored.ID == 0 {
		_, err = s.Insert(stored)
	} else {
		_, err = s.ID(stored.ID).Cols("hermes_url", "hermes_key", "hermes_enabled", "hermes_watch_mail", "hermes_watched_at").Update(stored)
	}
	if err != nil {
		_ = s.Rollback()
		return nil, err
	}
	if err := s.Commit(); err != nil {
		return nil, err
	}
	stored.fillComputed()
	return stored, nil
}

func readAgentConfig(userID int64) (*AgentConfig, error) {
	s := db.NewReadSession()
	defer s.Close()
	return getAgentConfig(s, userID)
}

// HermesFor returns a client for the user's Hermes agent, or why there is none.
func HermesFor(a web.Auth) (*hermes.Client, error) {
	u, err := user.GetFromAuth(a)
	if err != nil {
		return nil, ErrGenericForbidden{}
	}
	cfg, err := readAgentConfig(u.ID)
	if err != nil {
		return nil, err
	}
	if !cfg.HermesEnabled || cfg.HermesURL == "" || !hermes.Available() {
		return nil, ErrAgentNotConfigured{Agent: AgentHermes}
	}
	client, err := hermes.New(cfg.HermesURL, cfg.HermesKey)
	return client, HermesError(err)
}

func loadAgentChat(a web.Auth, chat *AgentChat) error {
	s := db.NewReadSession()
	defer s.Close()
	can, _, err := chat.CanRead(s, a)
	if err != nil {
		return err
	}
	if !can {
		return ErrGenericForbidden{}
	}
	return nil
}

// AgentChatRun returns the client that can control a run, if the run is the user's.
func AgentChatRun(a web.Auth, runID string) (*hermes.Client, error) {
	// Chats have no run until Hermes accepted the first message.
	if runID == "" {
		return nil, ErrAgentChatDoesNotExist{}
	}
	client, err := HermesFor(a)
	if err != nil {
		return nil, err
	}
	return client, loadAgentChat(a, &AgentChat{RunID: runID})
}

func agentChatTitle(message string) string {
	title := []rune(strings.Join(strings.Fields(message), " "))
	if len(title) > agentChatTitleLength {
		return strings.TrimSpace(string(title[:agentChatTitleLength-1])) + "…"
	}
	return string(title)
}

func newAgentSessionID() (string, error) {
	random, err := utils.CryptoRandomString(32)
	return "opentick-" + random, err
}

func agentChatLocation(a web.Auth, timezone string) *time.Location {
	if timezone != "" && timezone != "Local" {
		if loc, err := time.LoadLocation(timezone); err == nil {
			return loc
		}
	}
	if u, err := user.GetFromAuth(a); err == nil && u.Timezone != "" {
		if loc, err := time.LoadLocation(u.Timezone); err == nil {
			return loc
		}
	}
	return config.GetTimeZone()
}

// SendAgentChatMessage sends a message to the user's Hermes agent, in the main chat when chatID is 0.
func SendAgentChatMessage(ctx context.Context, a web.Auth, chatID int64, message, timezone string) (*AgentChat, error) {
	client, err := HermesFor(a)
	if err != nil {
		return nil, err
	}
	message = strings.TrimSpace(message)
	chat := &AgentChat{ID: chatID}
	if chatID != 0 {
		err = loadAgentChat(a, chat)
	} else {
		chat, err = mainAgentChat(a, message)
	}
	if err != nil {
		return nil, err
	}
	if err := agentChatIdle(ctx, client, chat); err != nil {
		return nil, err
	}
	chat.Unread = false
	if err := startAgentChatRun(ctx, client, chat, message, agentChatInstructionsFor(a, chat, timezone)); err != nil {
		return nil, err
	}
	return chat, nil
}

// mainAgentChat returns the user's lasting chat, or a new one that is not stored yet.
func mainAgentChat(a web.Auth, firstMessage string) (*AgentChat, error) {
	u, err := user.GetFromAuth(a)
	if err != nil {
		return nil, err
	}
	s := db.NewReadSession()
	defer s.Close()
	chat := &AgentChat{}
	has, err := s.Where("user_id = ? AND main = ?", u.ID, true).OrderBy("id").Get(chat)
	if err != nil || has {
		return chat, err
	}
	chat = &AgentChat{
		UserID: u.ID,
		Main:   true,
		Title:  agentChatTitle(firstMessage),
	}
	chat.SessionID, err = newAgentSessionID()
	return chat, err
}

// agentChatIdle makes sure the latest message was answered: only the latest run can be followed and approved.
func agentChatIdle(ctx context.Context, client *hermes.Client, chat *AgentChat) error {
	if chat.RunID == "" {
		return nil
	}
	run, err := client.Run(ctx, chat.RunID)
	if errors.Is(err, hermes.ErrNotFound) {
		// Hermes forgets finished runs after a while.
		return nil
	}
	if err != nil {
		return HermesError(err)
	}
	if !run.Finished() {
		return ErrAgentChatBusy{}
	}
	return nil
}

func agentChatInstructionsFor(a web.Auth, chat *AgentChat, timezone string) string {
	loc := agentChatLocation(a, timezone)
	instructions := fmt.Sprintf(agentChatInstructions, time.Now().In(loc).Format("Monday, 2 January 2006, 15:04"), loc)
	if chat.Opening != "" {
		instructions += fmt.Sprintf(agentChatOpening, chat.Opening)
	}
	return instructions
}

// startAgentChatRun has Hermes answer a message and stores the chat with its new run.
func startAgentChatRun(ctx context.Context, client *hermes.Client, chat *AgentChat, message, instructions string) (err error) {
	chat.RunID, err = client.Start(ctx, chat.SessionID, message, instructions)
	if err != nil {
		return HermesError(err)
	}

	s := db.NewSession()
	defer s.Close()
	if chat.ID == 0 {
		_, err = s.Insert(chat)
	} else {
		_, err = s.ID(chat.ID).Cols("run_id", "unread").Update(chat)
	}
	if err == nil {
		err = s.Commit()
	}
	if err != nil {
		_ = s.Rollback()
		// Nobody could answer or stop the run anymore.
		if stopErr := client.Stop(context.WithoutCancel(ctx), chat.RunID); stopErr != nil {
			log.Errorf("Could not stop the Hermes run %s: %s", chat.RunID, stopErr)
		}
		return err
	}
	return nil
}

// AgentChatWithMessages is a chat with everything said in it.
type AgentChatWithMessages struct {
	ID       int64                `json:"id" readOnly:"true" doc:"The id of this conversation."`
	RunID    string               `json:"run_id" readOnly:"true" doc:"The run that answers, or answered, the latest message."`
	Title    string               `json:"title" readOnly:"true" doc:"The start of the first message."`
	Running  bool                 `json:"running" readOnly:"true" doc:"Whether the latest message is still being answered. Follow it through the events of run_id."`
	Messages []hermes.ChatMessage `json:"messages" readOnly:"true" doc:"The messages, oldest first. Empty when Hermes no longer has them."`
}

func markAgentChatRead(chatID int64) error {
	s := db.NewSession()
	defer s.Close()
	// Being read is no news, so the chat keeps its place in the list.
	if _, err := s.ID(chatID).NoAutoTime().Cols("unread").Update(&AgentChat{}); err != nil {
		_ = s.Rollback()
		return err
	}
	return s.Commit()
}

// ReadAgentChat returns one of the user's chats with its messages, which are read from then on.
func ReadAgentChat(ctx context.Context, a web.Auth, chatID int64) (*AgentChatWithMessages, error) {
	client, err := HermesFor(a)
	if err != nil {
		return nil, err
	}
	stored := &AgentChat{ID: chatID}
	if err := loadAgentChat(a, stored); err != nil {
		return nil, err
	}
	chat := &AgentChatWithMessages{
		ID:       stored.ID,
		RunID:    stored.RunID,
		Title:    stored.Title,
		Messages: []hermes.ChatMessage{},
	}
	if stored.Opening != "" {
		chat.Messages = append(chat.Messages, hermes.ChatMessage{
			Role: "assistant",
			Text: stored.Opening,
		})
	}
	if stored.Unread {
		if err := markAgentChatRead(stored.ID); err != nil {
			return nil, err
		}
	}
	messages, err := client.Messages(ctx, stored.SessionID)
	if errors.Is(err, hermes.ErrNotFound) {
		return chat, nil
	}
	if err != nil {
		return nil, HermesError(err)
	}
	chat.Messages = append(chat.Messages, messages...)
	if chat.RunID != "" {
		run, err := client.Run(ctx, chat.RunID)
		if err != nil && !errors.Is(err, hermes.ErrNotFound) {
			return nil, HermesError(err)
		}
		chat.Running = err == nil && !run.Finished()
	}
	return chat, nil
}

// DeleteAgentChatMessages deletes what Hermes stored of a chat, before the chat itself is deleted.
func DeleteAgentChatMessages(ctx context.Context, a web.Auth, chatID int64) error {
	client, err := HermesFor(a)
	if err != nil {
		return err
	}
	chat := &AgentChat{ID: chatID}
	if err := loadAgentChat(a, chat); err != nil {
		return err
	}
	if err := client.DeleteSession(ctx, chat.SessionID); err != nil && !errors.Is(err, hermes.ErrNotFound) {
		return HermesError(err)
	}
	return nil
}
