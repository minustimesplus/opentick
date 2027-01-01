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

package mcp

import (
	"net/http"
	"strings"

	"github.com/danielgtaylor/huma/v2"
)

func toolNameFor(operationID string) string {
	if o, ok := toolOverrides[operationID]; ok && o.name != "" {
		return o.name
	}
	return strings.ReplaceAll(operationID, "-", "_")
}

// toolOverride renames a tool, replaces its description and names its positional CLI arguments.
type toolOverride struct {
	name        string
	description string
	positional  []string
}

// The contact tools keep the Personal CRM agent's names and wording, so prompts and scripts written for it carry over.
var toolOverrides = map[string]toolOverride{
	"contacts-search": {
		name:        "search_contacts",
		description: "Find contacts by structured filters and/or free text. Each result says why it matched (e.g. \"school: Sciences Po (Master, 2019–2021)\"), so you can check edge cases before acting. Tip: call distinct_values first to discover spelling variants of a school, company or location. Pass ids_only to get every matching id for a bulk write.",
		positional:  []string{"text"},
	},
	"contacts-read": {
		name:        "get_contact",
		description: "Everything about one contact: fields, experience, education, notes, tags and groups.",
		positional:  []string{"id"},
	},
	"contacts-distinct-values": {
		name:        "distinct_values",
		description: "List the distinct values of a field across all contacts, with how many contacts have each. Use it to find every spelling of a school, company or city before searching.",
		positional: []string{
			"field",
			"contains",
		},
	},
	"contact-groups-list": {
		name:        "list_groups",
		description: "All groups with id, name, description, color and member count.",
	},
	"contact-tags-list": {
		name:        "list_tags",
		description: "All tags with id, name and how many contacts have each.",
	},
	"contact-groups-create": {
		name:        "create_group",
		description: "Create a group. If one with the same name (ignoring case) exists, it is reused and updated.",
		positional:  []string{"name"},
	},
	"contact-groups-update": {
		name:        "update_group",
		description: "Rename a group or change its description or color. Takes the group id from list_groups; only the fields you pass change.",
		positional:  []string{"id"},
	},
	"contacts-add-to-group": {
		name:        "add_to_group",
		description: "Add contacts to a group. Reports how many were added, how many were already members, and unknown ids. Use dry_run to preview.",
		positional:  []string{"group"},
	},
	"contacts-remove-from-group": {
		name:        "remove_from_group",
		description: "Remove contacts from a group. The contacts themselves stay. Reports how many were removed, how many were not members, and unknown ids. Use dry_run to preview.",
		positional:  []string{"group"},
	},
	"contacts-tag": {
		name:        "tag_contacts",
		description: "Add a tag to contacts (the tag is created if needed). Reports how many were tagged, how many already had it, and unknown ids. Use dry_run to preview.",
		positional:  []string{"tag"},
	},
	"contacts-untag": {
		name:        "untag_contacts",
		description: "Remove a tag from contacts. Reports how many were untagged, how many did not have it, and unknown ids. Use dry_run to preview.",
		positional:  []string{"tag"},
	},
	"contacts-update": {
		name:        "update_contact",
		description: "Set fields on a contact: full_name, headline, company, title, location, email, phone, linkedin_url, birthday (YYYY-MM-DD or MM-DD) and about, last_contacted (a day as midnight UTC) and keep_in_touch_days. Only the fields you pass change; an empty string clears a field. Edited fields are locked so LinkedIn enrichment won't overwrite them, the same as editing in the app.",
		positional:  []string{"id"},
	},
	"contacts-create": {
		name:        "create_contact",
		description: "Create a contact. Needs a name, LinkedIn URL or email. Refuses if one with the same LinkedIn URL or email already exists (the error names it) unless allow_duplicate is set.",
		positional:  []string{"full_name"},
	},
	"contacts-notes-create": {
		name:        "add_note",
		description: "Add a note to a contact.",
		positional: []string{
			"id",
			"body",
		},
	},
	"contacts-experiences-create": {
		name:        "add_experience",
		description: "Add a job to a contact's experience. Needs a company or a title; leave end_date out for a current job. Locks the list against LinkedIn re-imports, like a hand edit.",
		positional:  []string{"id"},
	},
	"contacts-educations-create": {
		name:        "add_education",
		description: "Add a school to a contact's education. Locks the list against LinkedIn re-imports, like a hand edit.",
		positional:  []string{"id"},
	},
	"contacts-list": {
		name:        "list_contacts",
		description: "List contacts page by page, most recently updated first. To find someone, search_contacts is better.",
	},
	"contacts-delete": {
		name:        "delete_contact",
		description: "Delete one contact with their history, notes and photo. This cannot be undone, so only do it when the user asked for this contact to be deleted.",
		positional:  []string{"id"},
	},
	"contacts-linkedin-lookup": {
		name:        "find_contact_by_linkedin",
		description: "Find the contact behind a LinkedIn profile URL. Tracking parameters and case don't matter. Fails with not found when there is none.",
		positional:  []string{"url"},
	},
	"contacts-linkedin-queue": {
		name:        "linkedin_queue",
		description: "Contacts that have a LinkedIn URL but no experience or education yet: the ones the desktop app reads from LinkedIn next. A contact you create with a linkedin_url joins this list.",
	},
	"contacts-notes-update": {
		name:        "update_note",
		description: "Change the text of a note on a contact. Takes the contact id and the note's id from get_contact.",
		positional:  []string{"id", "entry"},
	},
	"contacts-notes-delete": {
		name:        "delete_note",
		description: "Delete a note from a contact. Takes the contact id and the note's id from get_contact.",
		positional:  []string{"id", "entry"},
	},
	"contacts-experiences-update": {
		name:        "update_experience",
		description: "Change a job in a contact's experience. Takes the contact id and the job's id from get_contact. Locks the list against LinkedIn re-imports, like a hand edit.",
		positional:  []string{"id", "entry"},
	},
	"contacts-experiences-delete": {
		name:        "delete_experience",
		description: "Remove a job from a contact's experience. Takes the contact id and the job's id from get_contact. Locks the list against LinkedIn re-imports, like a hand edit.",
		positional:  []string{"id", "entry"},
	},
	"contacts-educations-update": {
		name:        "update_education",
		description: "Change a school in a contact's education. Takes the contact id and the school's id from get_contact. Locks the list against LinkedIn re-imports, like a hand edit.",
		positional:  []string{"id", "entry"},
	},
	"contacts-educations-delete": {
		name:        "delete_education",
		description: "Remove a school from a contact's education. Takes the contact id and the school's id from get_contact. Locks the list against LinkedIn re-imports, like a hand edit.",
		positional:  []string{"id", "entry"},
	},
	"contact-groups-read": {
		name:        "get_group",
		description: "One group with its name, description, color and member count.",
		positional:  []string{"id"},
	},
	"contact-groups-delete": {
		name:        "delete_group",
		description: "Delete a group. Its contacts stay.",
		positional:  []string{"id"},
	},
	"contact-tags-update": {
		name:        "update_tag",
		description: "Rename a tag or change its color. Takes the tag id from list_tags.",
		positional:  []string{"id"},
	},
	"contacts-tasks-create": {
		name:        "link_task_to_contact",
		description: "Link an existing task to a contact, so it shows on their page. Create the task first with tasks_create.",
		positional:  []string{"id", "task_id"},
	},
	"contacts-tasks-delete": {
		name:        "unlink_task_from_contact",
		description: "Take a task off a contact. The task itself stays.",
		positional:  []string{"id", "task"},
	},
	"contact-tags-delete": {
		name:        "delete_tag",
		description: "Delete a tag and take it off every contact. The contacts stay.",
		positional:  []string{"id"},
	},
}

// readOnlyPosts are POST operations that change nothing, so read-only tokens get them.
var readOnlyPosts = map[string]bool{
	"contacts-search": true,
}

func readsOnly(op *huma.Operation) bool {
	return op.Method == http.MethodGet || readOnlyPosts[op.OperationID]
}

type toolTier int

const (
	catalogTool toolTier = iota
	typedTool
)

// Everything a user does in the app is listed, so an agent can do it too. Credentials, sign-in, account deletion,
// webhooks, public link shares, file transfer, imports and admin routes are deliberately absent, and so are bulk
// deletes, merging contacts and emptying the trash: an agent deletes one thing at a time.
var exposedOperations = map[string]toolTier{
	"agents-dispatches-list":                catalogTool,
	"buckets-create":                        catalogTool,
	"buckets-delete":                        catalogTool,
	"buckets-list":                          catalogTool,
	"buckets-update":                        catalogTool,
	"calendar-subscriptions-create":         typedTool,
	"calendar-subscriptions-delete":         typedTool,
	"calendar-subscriptions-events":         typedTool,
	"calendar-subscriptions-events-archive": typedTool,
	"calendar-subscriptions-list":           typedTool,
	"calendar-subscriptions-read":           typedTool,
	"calendar-subscriptions-update":         typedTool,
	"contact-groups-create":                 typedTool,
	"contact-groups-delete":                 typedTool,
	"contact-groups-list":                   typedTool,
	"contact-groups-read":                   catalogTool,
	"contact-groups-update":                 typedTool,
	"contact-tags-delete":                   typedTool,
	"contact-tags-list":                     typedTool,
	"contact-tags-update":                   catalogTool,
	"contacts-add-to-group":                 typedTool,
	"contacts-create":                       typedTool,
	"contacts-delete":                       typedTool,
	"contacts-distinct-values":              typedTool,
	"contacts-educations-create":            typedTool,
	"contacts-educations-delete":            typedTool,
	"contacts-educations-update":            typedTool,
	"contacts-experiences-create":           typedTool,
	"contacts-experiences-delete":           typedTool,
	"contacts-experiences-update":           typedTool,
	"contacts-linkedin-lookup":              typedTool,
	"contacts-linkedin-queue":               catalogTool,
	"contacts-list":                         catalogTool,
	"contacts-notes-create":                 typedTool,
	"contacts-notes-delete":                 typedTool,
	"contacts-notes-update":                 typedTool,
	"contacts-read":                         typedTool,
	"contacts-remove-from-group":            typedTool,
	"contacts-search":                       typedTool,
	"contacts-tag":                          typedTool,
	"contacts-tasks-create":                 catalogTool,
	"contacts-tasks-delete":                 catalogTool,
	"contacts-untag":                        typedTool,
	"contacts-update":                       typedTool,
	"countdowns-create":                     typedTool,
	"countdowns-delete":                     typedTool,
	"countdowns-list":                       typedTool,
	"countdowns-read":                       typedTool,
	"countdowns-update":                     typedTool,
	"filters-create":                        catalogTool,
	"filters-delete":                        catalogTool,
	"filters-read":                          catalogTool,
	"filters-update":                        catalogTool,
	"focus-sessions-create":                 typedTool,
	"focus-sessions-delete":                 typedTool,
	"focus-sessions-list":                   typedTool,
	"focus-sessions-read":                   typedTool,
	"focus-sessions-stats":                  typedTool,
	"focus-sessions-update":                 typedTool,
	"habits-checkins-delete":                typedTool,
	"habits-checkins-list":                  typedTool,
	"habits-checkins-set":                   typedTool,
	"habits-create":                         typedTool,
	"habits-delete":                         typedTool,
	"habits-list":                           typedTool,
	"habits-read":                           typedTool,
	"habits-stats":                          typedTool,
	"habits-update":                         typedTool,
	"labels-create":                         typedTool,
	"labels-delete":                         typedTool,
	"labels-list":                           typedTool,
	"labels-read":                           typedTool,
	"labels-update":                         typedTool,
	"notifications-delete-all":              catalogTool,
	"notifications-list":                    catalogTool,
	"notifications-mark-all-read":           catalogTool,
	"notifications-mark-read":               catalogTool,
	"project-invitations-accept":            catalogTool,
	"project-invitations-create":            catalogTool,
	"project-invitations-decline":           catalogTool,
	"project-invitations-delete":            catalogTool,
	"project-invitations-list":              catalogTool,
	"project-invitations-received":          catalogTool,
	"project-tasks-list":                    catalogTool,
	"project-teams-create":                  catalogTool,
	"project-teams-delete":                  catalogTool,
	"project-teams-list":                    catalogTool,
	"project-teams-update":                  catalogTool,
	"project-time-entries-list":             catalogTool,
	"project-users-create":                  catalogTool,
	"project-users-delete":                  catalogTool,
	"project-users-list":                    catalogTool,
	"project-users-update":                  catalogTool,
	"project-view-buckets-tasks-list":       catalogTool,
	"project-view-tasks-list":               catalogTool,
	"project-views-create":                  catalogTool,
	"project-views-delete":                  catalogTool,
	"project-views-list":                    catalogTool,
	"project-views-read":                    catalogTool,
	"project-views-update":                  catalogTool,
	"projects-agent-settings-read":          catalogTool,
	"projects-agent-settings-update":        catalogTool,
	"projects-create":                       typedTool,
	"projects-delete":                       typedTool,
	"projects-duplicate":                    catalogTool,
	"projects-list":                         typedTool,
	"projects-read":                         typedTool,
	"projects-update":                       typedTool,
	"projects-users-search":                 catalogTool,
	"reactions-create":                      catalogTool,
	"reactions-delete":                      catalogTool,
	"reactions-list":                        catalogTool,
	"task-assignees-bulk":                   catalogTool,
	"task-assignees-create":                 typedTool,
	"task-assignees-delete":                 typedTool,
	"task-assignees-list":                   typedTool,
	"task-attachments-delete":               catalogTool,
	"task-attachments-list":                 catalogTool,
	"task-bucket-update":                    catalogTool,
	"task-comments-create":                  typedTool,
	"task-comments-delete":                  typedTool,
	"task-comments-list":                    typedTool,
	"task-comments-read":                    typedTool,
	"task-comments-update":                  typedTool,
	"task-labels-bulk-replace":              catalogTool,
	"task-labels-create":                    catalogTool,
	"task-labels-delete":                    catalogTool,
	"task-labels-list":                      catalogTool,
	"task-time-entries-list":                catalogTool,
	"tasks-agent-dispatches-create":         catalogTool,
	"tasks-agent-dispatches-list":           catalogTool,
	"tasks-agent-prompt":                    catalogTool,
	"tasks-bulk-create":                     catalogTool,
	"tasks-bulk-update":                     catalogTool,
	"tasks-create":                          typedTool,
	"tasks-delete":                          typedTool,
	"tasks-duplicate":                       catalogTool,
	"tasks-list":                            typedTool,
	"tasks-mark-read":                       catalogTool,
	"tasks-position-update":                 catalogTool,
	"tasks-read":                            typedTool,
	"tasks-read-by-index":                   catalogTool,
	"tasks-relations-create":                catalogTool,
	"tasks-relations-delete":                catalogTool,
	"tasks-skip-occurrence":                 typedTool,
	"tasks-trash-delete":                    catalogTool,
	"tasks-trash-list":                      typedTool,
	"tasks-trash-restore":                   typedTool,
	"tasks-update":                          typedTool,
	"teams-create":                          catalogTool,
	"teams-delete":                          catalogTool,
	"teams-list":                            catalogTool,
	"teams-members-add":                     catalogTool,
	"teams-members-remove":                  catalogTool,
	"teams-members-toggle-admin":            catalogTool,
	"teams-read":                            catalogTool,
	"teams-update":                          catalogTool,
	"time-entries-create":                   catalogTool,
	"time-entries-delete":                   catalogTool,
	"time-entries-list":                     catalogTool,
	"time-entries-read":                     catalogTool,
	"time-entries-timer-stop":               catalogTool,
	"time-entries-update":                   catalogTool,
	"users-search":                          typedTool,
	"weights-delete":                        typedTool,
	"weights-list":                          typedTool,
	"weights-set":                           typedTool,
}

// ExposedToolNames are the tool names the allow-list can produce. Exported so tests can check it against the live v2 routes.
func ExposedToolNames() []string {
	names := make([]string, 0, len(exposedOperations))
	for id := range exposedOperations {
		names = append(names, toolNameFor(id))
	}
	return names
}

func exposure(operationID string, op *huma.Operation) (typed bool, ok bool) {
	tier, exposed := exposedOperations[operationID]
	if !exposed {
		return false, false
	}
	if op.RequestBody != nil {
		if _, schema := bodyMedia(op); schema == nil {
			return false, false
		}
	}
	return tier == typedTool, true
}
func bodyMedia(op *huma.Operation) (contentType string, schema *huma.Schema) {
	if op.RequestBody == nil {
		return "", nil
	}
	for _, ct := range []string{
		"application/json",
		"application/merge-patch+json",
	} {
		if m := op.RequestBody.Content[ct]; m != nil && m.Schema != nil {
			return ct, m.Schema
		}
	}
	return "", nil
}
