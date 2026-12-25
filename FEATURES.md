# OpenTick feature status

What OpenTick does today compared with TickTick, checked against the code in `web/`, `web-desktop/` and `pkg/`. A control that is shown in the UI but doesn't change anything yet counts as **not implemented**.

Legend: ✅ implemented · ❌ not implemented

## Tasks

| Feature | Status |
| --- | --- |
| Create, edit, complete and delete tasks | ✅ |
| Quick add with smart parsing (dates, times, repeats, `!priority`, `#tags`, `~list`) and suggestions, in English and French | ✅ |
| Due dates, all-day and timed tasks, time ranges | ✅ |
| Priorities (high / medium / low / none) | ✅ |
| Tags (add, create, color) | ✅ |
| Markdown descriptions with slash commands | ✅ |
| Subtasks / checklist items | ✅ |
| Reminders | ✅ |
| Recurring tasks (RRULE, weekdays, after completion, end conditions) | ✅ |
| Assignees | ✅ |
| Comments | ✅ |
| Attachments | ✅ |
| "Won't do" status | ✅ |
| Duplicate a task | ✅ |
| Right-click context menu (date, priority, move, duplicate, delete) | ✅ |
| Drag tasks between lists, manual ordering | ✅ |
| Sort by date, priority, title, created or custom order; show/hide completed | ✅ |
| Trash with restore | ✅ |

## Lists and views

| Feature | Status |
| --- | --- |
| Smart lists: Today, Next 7 days, Inbox, Completed, Tags | ✅ |
| Custom lists (create, edit, color, archive, delete) | ✅ |
| Folders / nested lists | ✅ |
| Saved filters (custom smart lists) | ✅ |
| List, kanban and timeline views per list | ✅ |
| Search | ✅ |
| Calendar: day / week / month, drag to create, continuous month scrolling | ✅ |
| Subscribed external calendars (ICS) | ✅ |
| Eisenhower matrix | ✅ |
| Resizable sidebar and detail pane | ✅ |
| Phone layout for the web app | ✅ |
| Smart list visibility settings | ✅ |

## Productivity

| Feature | Status |
| --- | --- |
| Pomodoro / focus timer with session history | ✅ |
| Habit tracker | ✅ |
| Countdowns, anniversaries and birthdays | ✅ |
| Statistics and achievement score | ✅ |

## Collaboration

| Feature | Status |
| --- | --- |
| Share lists with users and teams | ✅ |
| Collaboration settings (accept invitations automatically, notifications about shared lists) | ✅ |

## Account, sync and settings

| Feature | Status |
| --- | --- |
| Username / password login, two-factor auth on login | ✅ |
| Clerk sign in (hosted) | ✅ |
| Account settings, avatar upload with crop | ✅ |
| Appearance: theme, colors, background image and blur | ✅ |
| Date & time settings (week start, 12/24h, date format, week numbers) | ✅ |
| Interface in English and French (follows the system language) | ✅ |
| Background sync every minute and on window focus | ✅ |
| CSV backup export and import | ✅ |
| MCP server settings and API tokens for AI clients | ✅ |
| MCP tools for people (search with match reasons, bulk tag/group with dry run; Personal CRM tool names) | ✅ |
| Command line client (`otk`) with the same tools as the MCP server | ✅ |
| Email commands for AI agents without MCP (add, change, complete, delete or skip repeating tasks by mailing a private address; read over IMAP) | ✅ |
| Focus timer desktop notifications | ✅ |
| Language picker | ✅ |
| Keyboard shortcuts, customizable, and a command menu (`Ctrl+K`) | ✅ |
| Turn views on and off, notification settings, default lists | ✅ |
| Task reminder notifications while the app is open, and by email | ✅ |
| Web push reminders while the app is closed | ❌ |
| Import TickTick backups | ✅ |
| Import from Todoist and others in the app | ❌ |
| Two-way sync with Google, Outlook or iCloud calendars | ❌ |

## Platforms

| Feature | Status |
| --- | --- |
| Web app | ✅ |
| Docker image | ✅ |
| Hosted deployment (Heroku, Neon, S3) | ✅ |
| Linux desktop app (.deb, AppImage; x64) with auto update | ✅ |
| macOS desktop app (can be built from source, not released) | ❌ |
| Windows desktop app (can be built from source, not released) | ❌ |
| Android app, offline-first, with home screen widgets | ✅ |
| iOS app | ❌ |
| Browser extension for adding tasks (the one in `browser-extension/` imports LinkedIn contacts) | ❌ |

## Totals

**59 of 66 features implemented (89%).** Recount and update the badge in the README when this file changes.
