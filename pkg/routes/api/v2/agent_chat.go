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
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"reflect"
	"time"

	"code.vikunja.io/api/pkg/models"
	"code.vikunja.io/api/pkg/modules/hermes"
	"code.vikunja.io/api/pkg/web/handler"

	"github.com/danielgtaylor/huma/v2"
	"github.com/danielgtaylor/huma/v2/adapters/humaecho"
)

// The desktop app and most proxies give up on a connection that stays silent.
const agentChatPing = 5 * time.Second

type agentChatListBody struct {
	Body Paginated[*models.AgentChat]
}

type agentChatRunInput struct {
	RunID string `path:"id" maxLength:"100" doc:"The run_id of the conversation. Only the latest run of a conversation can be used."`
}

// RegisterAgentChatRoutes wires the chat with a user's own Hermes agent onto the Huma API.
func RegisterAgentChatRoutes(api huma.API) {
	tags := []string{"agents"}

	Register(api, huma.Operation{
		OperationID: "agents-chat-config-update",
		Summary:     "Connect your Hermes agent",
		Description: "Replaces the authenticated user's connection to a Hermes agent. While enabled is true the connection is tried first and nothing is saved when Hermes does not answer or refuses the key (424). An empty key keeps the stored one; an empty url removes the connection. With watch_mail, the agent also brings up new email on its own. Returns the whole agent setup, without the key.",
		Method:      http.MethodPut,
		Path:        "/agents/chat/config",
		Tags:        tags,
	}, agentChatConfigUpdate)

	Register(api, huma.Operation{
		OperationID: "agents-chat-runs-create",
		Summary:     "Send a message to your agent",
		Description: "Starts answering a message in the user's lasting conversation, which the first message creates, or in the older one given by session_id. Follow the answer through the events of the returned run_id. A conversation answers one message at a time; sending another one earlier is a 409.",
		Method:      http.MethodPost,
		Path:        "/agents/chat/runs",
		Tags:        tags,
	}, agentChatRunCreate)

	Register(api, huma.Operation{
		OperationID: "agents-chat-runs-events",
		Summary:     "Follow an answer",
		Description: "Streams the answer as server-sent events, each one JSON object, from its beginning even when joined later. The stream ends after a done, stopped or error event. When it ends without one, the connection to the agent was lost: open it again. Closing it does not stop the agent.",
		Method:      http.MethodGet,
		Path:        "/agents/chat/runs/{id}/events",
		Tags:        tags,
		Responses: map[string]*huma.Response{
			"200": {
				Description: "The events of the answer.",
				Content: map[string]*huma.MediaType{
					"text/event-stream": {
						Schema: api.OpenAPI().Components.Schemas.Schema(reflect.TypeOf(hermes.ChatEvent{}), true, "AgentChatEvent"),
					},
				},
			},
			"default": defaultErrorResponse(api),
		},
	}, agentChatRunEvents)

	Register(api, huma.Operation{
		OperationID:   "agents-chat-runs-approval",
		Summary:       "Allow or deny a change",
		Description:   "Answers one approval event. Allowing covers this one call only: there is no way to allow later ones in advance. A request that was already answered or has expired is a 409.",
		Method:        http.MethodPost,
		Path:          "/agents/chat/runs/{id}/approval",
		DefaultStatus: http.StatusNoContent,
		Tags:          tags,
	}, agentChatRunApproval)

	Register(api, huma.Operation{
		OperationID:   "agents-chat-runs-stop",
		Summary:       "Stop an answer",
		Description:   "Asks the agent to stop. It does so at the next safe point, after which the events end with a stopped event. Changes already made are kept.",
		Method:        http.MethodPost,
		Path:          "/agents/chat/runs/{id}/stop",
		DefaultStatus: http.StatusNoContent,
		Tags:          tags,
	}, agentChatRunStop)

	Register(api, huma.Operation{
		OperationID: "agents-chat-sessions-list",
		Summary:     "List your conversations",
		Description: "Returns the authenticated user's own conversations with their agent, the latest first, without messages.",
		Method:      http.MethodGet,
		Path:        "/agents/chat/sessions",
		Tags:        tags,
	}, agentChatSessionsList)

	Register(api, huma.Operation{
		OperationID: "agents-chat-sessions-read",
		Summary:     "Get a conversation",
		Description: "Returns one of the authenticated user's conversations with its messages, read from the agent. Steps the agent took are left out. Marks it as read.",
		Method:      http.MethodGet,
		Path:        "/agents/chat/sessions/{id}",
		Tags:        tags,
	}, agentChatSessionsRead)

	Register(api, huma.Operation{
		OperationID: "agents-chat-sessions-delete",
		Summary:     "Delete a conversation",
		Description: "Deletes the conversation here and in the agent. What the agent put into its memory because of it is kept.",
		Method:      http.MethodDelete,
		Path:        "/agents/chat/sessions/{id}",
		Tags:        tags,
	}, agentChatSessionsDelete)
}

func init() { AddRouteRegistrar(RegisterAgentChatRoutes) }

func agentChatConfigUpdate(ctx context.Context, in *struct {
	Body models.HermesConnection
}) (*singleBody[models.AgentConfig], error) {
	a, err := authFromCtx(ctx)
	if err != nil {
		return nil, err
	}
	cfg, err := models.SaveHermesConnection(ctx, a, &in.Body)
	if err != nil {
		return nil, translateDomainError(err)
	}
	return &singleBody[models.AgentConfig]{Body: cfg}, nil
}

func agentChatRunCreate(ctx context.Context, in *struct {
	Body struct {
		Message   string `json:"message" minLength:"1" maxLength:"20000" pattern:"\\S" doc:"What the user wrote."`
		SessionID int64  `json:"session_id,omitempty" minimum:"0" doc:"An older conversation to continue. Leave it out for the lasting one."`
		Timezone  string `json:"timezone,omitempty" maxLength:"100" doc:"The user's IANA time zone, such as Europe/Berlin, so the agent gets today and tomorrow right. Defaults to the one in the user's settings."`
	}
}) (*singleBody[models.AgentChat], error) {
	a, err := authFromCtx(ctx)
	if err != nil {
		return nil, err
	}
	chat, err := models.SendAgentChatMessage(ctx, a, in.Body.SessionID, in.Body.Message, in.Body.Timezone)
	if err != nil {
		return nil, translateDomainError(err)
	}
	return &singleBody[models.AgentChat]{Body: chat}, nil
}

func agentChatRunEvents(ctx context.Context, in *agentChatRunInput) (*huma.StreamResponse, error) {
	a, err := authFromCtx(ctx)
	if err != nil {
		return nil, err
	}
	client, err := models.AgentChatRun(a, in.RunID)
	if err != nil {
		return nil, translateDomainError(err)
	}
	// Ends with the request, so closing the stream also closes the one to Hermes.
	return &huma.StreamResponse{Body: func(hctx huma.Context) {
		ctx, cancel := context.WithCancel(ctx)
		defer cancel()
		events := make(chan hermes.ChatEvent)
		go func() {
			defer close(events)
			_ = client.Stream(ctx, in.RunID, func(e hermes.ChatEvent) {
				select {
				case events <- e:
				case <-ctx.Done():
				}
			})
		}()
		writeAgentChatEvents(ctx, (*humaecho.Unwrap(hctx)).Response(), events)
	}}, nil
}

func writeAgentChatEvents(ctx context.Context, w http.ResponseWriter, events <-chan hermes.ChatEvent) {
	w.Header().Set("Content-Type", "text/event-stream")
	w.Header().Set("Cache-Control", "no-store")
	w.Header().Set("X-Accel-Buffering", "no") // nginx would hold the events back
	w.WriteHeader(http.StatusOK)

	send := func(text string) bool {
		if _, err := io.WriteString(w, text); err != nil {
			return false
		}
		return http.NewResponseController(w).Flush() == nil
	}
	ping := time.NewTicker(agentChatPing)
	defer ping.Stop()
	for ok := send(": open\n\n"); ok; {
		select {
		case <-ctx.Done():
			return
		case <-ping.C:
			ok = send(": ping\n\n")
		case e, more := <-events:
			if !more {
				return
			}
			data, err := json.Marshal(e)
			if err != nil {
				return
			}
			ok = send("data: " + string(data) + "\n\n")
		}
	}
}

func agentChatRunApproval(ctx context.Context, in *struct {
	RunID string `path:"id" maxLength:"100" doc:"The run_id of the conversation. Only the latest run of a conversation can be used."`
	Body  struct {
		ID      string `json:"id" minLength:"1" maxLength:"100" doc:"The id of the approval event."`
		Approve bool   `json:"approve" doc:"true allows this one call, false denies it."`
	}
}) (*emptyBody, error) {
	a, err := authFromCtx(ctx)
	if err != nil {
		return nil, err
	}
	client, err := models.AgentChatRun(a, in.RunID)
	if err != nil {
		return nil, translateDomainError(err)
	}
	if err := client.Answer(ctx, in.RunID, in.Body.ID, in.Body.Approve); err != nil {
		return nil, translateDomainError(models.HermesError(err))
	}
	return &emptyBody{}, nil
}

func agentChatRunStop(ctx context.Context, in *agentChatRunInput) (*emptyBody, error) {
	a, err := authFromCtx(ctx)
	if err != nil {
		return nil, err
	}
	client, err := models.AgentChatRun(a, in.RunID)
	if err != nil {
		return nil, translateDomainError(err)
	}
	if err := client.Stop(ctx, in.RunID); err != nil {
		return nil, translateDomainError(models.HermesError(err))
	}
	return &emptyBody{}, nil
}

func agentChatSessionsList(ctx context.Context, in *ListParams) (*agentChatListBody, error) {
	a, err := authFromCtx(ctx)
	if err != nil {
		return nil, err
	}
	result, _, total, err := handler.DoReadAll(ctx, &models.AgentChat{}, a, in.Q, in.Page, in.PerPage)
	if err != nil {
		return nil, translateDomainError(err)
	}
	items, ok := result.([]*models.AgentChat)
	if !ok {
		return nil, fmt.Errorf("agentChat.ReadAll returned unexpected type %T", result)
	}
	return &agentChatListBody{Body: NewPaginated(items, total, in.Page, in.PerPage)}, nil
}

func agentChatSessionsRead(ctx context.Context, in *struct {
	ID int64 `path:"id" minimum:"1" doc:"The id of the conversation."`
}) (*singleBody[models.AgentChatWithMessages], error) {
	a, err := authFromCtx(ctx)
	if err != nil {
		return nil, err
	}
	chat, err := models.ReadAgentChat(ctx, a, in.ID)
	if err != nil {
		return nil, translateDomainError(err)
	}
	return &singleBody[models.AgentChatWithMessages]{Body: chat}, nil
}

func agentChatSessionsDelete(ctx context.Context, in *struct {
	ID int64 `path:"id" minimum:"1" doc:"The id of the conversation."`
}) (*emptyBody, error) {
	a, err := authFromCtx(ctx)
	if err != nil {
		return nil, err
	}
	if err := models.DeleteAgentChatMessages(ctx, a, in.ID); err != nil {
		return nil, translateDomainError(err)
	}
	if err := handler.DoDelete(ctx, &models.AgentChat{ID: in.ID}, a); err != nil {
		return nil, translateDomainError(err)
	}
	return &emptyBody{}, nil
}
