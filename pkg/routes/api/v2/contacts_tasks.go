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
	"net/http"

	"code.vikunja.io/api/pkg/models"
	"code.vikunja.io/api/pkg/web"

	"github.com/danielgtaylor/huma/v2"
	"xorm.io/xorm"
)

// RegisterContactTaskRoutes wires the tasks linked to contacts, and merging contacts, onto the Huma API.
func RegisterContactTaskRoutes(api huma.API) {
	tags := []string{"contacts"}

	Register(api, huma.Operation{
		OperationID:   "contacts-tasks-create",
		Summary:       "Link a task to a contact",
		Description:   "Links an existing task the caller can read to a contact they own. Linking it again changes nothing. Only the contact's owner sees the link; the ids are in the contact's task_ids.",
		Method:        http.MethodPost,
		Path:          "/contacts/{id}/tasks",
		Tags:          tags,
		DefaultStatus: http.StatusOK,
	}, contactsTasksCreate)

	Register(api, huma.Operation{
		OperationID: "contacts-tasks-delete",
		Summary:     "Unlink a task from a contact",
		Description: "Removes the link. The task itself stays.",
		Method:      http.MethodDelete,
		Path:        "/contacts/{id}/tasks/{task}",
		Tags:        tags,
	}, contactsTasksDelete)

	Register(api, huma.Operation{
		OperationID: "contacts-merge",
		Summary:     "Merge contacts",
		Description: "Merges other contacts into this one and deletes them. This contact's values win and the others fill its gaps; values that lose are written into a note. " +
			"History, notes, tags, groups and linked tasks are combined. This cannot be undone.",
		Method:        http.MethodPost,
		Path:          "/contacts/{id}/merge",
		Tags:          tags,
		DefaultStatus: http.StatusOK,
	}, contactsMerge)
}

func init() { AddRouteRegistrar(RegisterContactTaskRoutes) }

func contactsTasksCreate(ctx context.Context, in *struct {
	ID   int64 `path:"id"`
	Body models.ContactTask
}) (*singleBody[models.ContactTask], error) {
	_, err := contactsTx(ctx, func(s *xorm.Session, a web.Auth) (bool, error) {
		c, err := updatableContact(s, a, in.ID)
		if err != nil {
			return false, err
		}
		return true, c.LinkTask(s, a, &in.Body)
	})
	if err != nil {
		return nil, err
	}
	return &singleBody[models.ContactTask]{Body: &in.Body}, nil
}

func contactsTasksDelete(ctx context.Context, in *struct {
	ID   int64 `path:"id"`
	Task int64 `path:"task" doc:"The id of the task."`
}) (*emptyBody, error) {
	err := contactEntryTx(ctx, in.ID, func(s *xorm.Session, c *models.Contact) error {
		return c.UnlinkTask(s, in.Task)
	})
	if err != nil {
		return nil, err
	}
	return &emptyBody{}, nil
}

func contactsMerge(ctx context.Context, in *struct {
	ID   int64 `path:"id" doc:"The contact to keep."`
	Body struct {
		ContactIDs []int64 `json:"contact_ids" minItems:"1" maxItems:"100" doc:"The contacts to merge into it. They are deleted."`
	}
}) (*singleBody[models.Contact], error) {
	c, err := contactsTx(ctx, func(s *xorm.Session, a web.Auth) (*models.Contact, error) {
		return models.MergeContacts(s, a, in.ID, in.Body.ContactIDs)
	})
	if err != nil {
		return nil, err
	}
	return &singleBody[models.Contact]{Body: c}, nil
}
