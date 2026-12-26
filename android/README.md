# OpenTick for Android

A native Android app (Kotlin, Jetpack Compose) that looks and works like TickTick's Android app:

- **Tasks**: list cards grouped by list (Today) or date (Next 7 Days), the list's emoji as its icon, its color as an accent bar, swipe right to complete and left to delete (with undo).
- **Chat with Hermes** or with Gemini (your own key, kept encrypted on the phone): answers stream in, Hermes asks before it changes something, and a notification tells you when it wrote first. **Plan my day** suggests a time for each task and moves what is left to tomorrow. **AI Features** in Settings sets up Hermes, Claude, Instinct, Gemini and MCP tokens. A task page shows what you sent to an agent and what came of it.
- **Drawer**: shortcuts to the chat, planner, focus timer, **countdowns** and **statistics**, then Today, Inbox, Summary, Tags, folders and lists with counts, filters, Completed, Won't Do, Trash and archived lists. Smart lists are set to Show, Hide or Show if not empty in Settings → General, shared with the web and desktop apps.
- **Per list** (shared with the web and desktop apps): sort by date, priority, title, created time or the web's custom order; show or hide completed tasks; and for lists, a **List**, **Kanban** or **Timeline** layout. Kanban sections live on the server, so the board needs a connection. On the timeline, long press a bar and drag to move it, or drag its ends to change its dates.
- **Subtasks** nest under their parent in lists (tap the arrow to fold them); the task page lists them with a done count, and you can add, tick off, swipe away and long press and drag them. **Pinned** tasks (⋮ → Pin, or long press → Pin) sit in a Pinned card on top of every list, synced with the web's pins.
- **Reorder** by long pressing a task and dragging it, in a list's List layout. Like on the web, this uses the list's custom order on the server (so it needs a connection) and switches the list to Custom sort; a long press without moving still opens the task's actions.
- **Task page**: the date sheet sets a **reminder** and a **repeat** (daily, weekdays, weekly, monthly, yearly, or a custom rule: every n days/weeks/months/years, weekdays, nth weekday, after completion, ends on a date or after n times), the same rules the web uses. The description shows as Markdown, with checklist items (`- [ ] item`) you can tick off; tap it to edit. With a server account it also shows **assignees** (tap + to assign people who share the list), **attachments** (open, add, delete) and **comments** (read, write, delete your own); these need a connection.
- **Lists**: long press one in the drawer to edit it (name, emoji, color, folder, context for AI bots, an agent that gets its new tasks), share, move, archive or delete it. Editing the name and color works offline, the rest needs a connection.
- **Sharing**: invite people by username or email, set what they may do, or make a join link. The bell in the drawer holds invitations and notifications. Links to OpenTick Cloud invitations can open the app; paste or share other servers' links into it. Settings → Collaborate sets whether invitations wait for your answer and which changes notify you.
- **Assigned to Me** smart list and **saved filters** in the drawer, made from lists, tags, dates, priorities and keywords, or as text. Filters are evaluated by the server, so their tasks load when online.
- **Summary** of what you completed over a day, week or month, to copy as Markdown.
- **Select** several tasks (list ⋮ menu, or long press a task) to reschedule, prioritize, move, tag, complete or delete them at once.
- **Quick add** with the web's smart recognition in English and French, with time ranges, repeats and assignees: `Call mom every friday 5pm-6pm #family !high ~Personal`.
- **Calendar** with TickTick's six views: List, Year, Month, Week (default), 3 Day and Day.  In Week, 3 Day and Day, swipe sideways to scroll day by day (the Week view locks back onto a week when you stop close to one). Tasks with a start and end show as blocks; tap an empty slot to add a task there. The night hours (0–6 and 21–24) fold into a band each, like on the web; tap a band to show all hours and ⌃ at the top to fold them again. The phone remembers this on its own, separate from the web and desktop apps. Events of calendars you subscribed to (ICS feeds) show alongside your tasks, read-only; the phone keeps the months it loaded (at least this month and the next), so your timetable still shows offline. Tap one for its details, and add, edit, show or hide calendars from the ⋮ menu → Subscribed Calendars.
- **Eisenhower Matrix** and **Search**.
- **Focus**: pomodoros or a stopwatch, on a task if you like, with breaks, white noise, statistics and records you can add, note or delete. Sessions sync with the web; those made offline are sent later.
- **Habits**, like on the web: each habit with its last 7 days, streak and a check button (a ring that fills for counters such as 8 glasses of water). Tap a day dot to check it in, tap a habit for its streaks, completion rate and month calendar, long press to reorder, edit, archive or delete. Weigh-in habits ask for your weight; the ⚖ button shows the weight log with its 30 day chart and 7/30 day change.
- **People**: your contacts, searchable by name, company, school, tags or notes, sorted by name, company, location or recently updated, filtered by group or tag. A contact's page has Call, Message, Email and LinkedIn buttons, its groups and tags, editable fields (edited fields are locked against imports; tap the lock to unlock), experience, education, notes and photo. LinkedIn imports and the stats globe stay on the web. **Numbers from phone contacts** (the contact card icon at the top) compares the phone's contacts with People by email and name and suggests numbers to add; nothing is saved until you tap Add or Replace, Ignore hides a suggestion until that contact gets a new number, and the phone's contacts are never uploaded.
- **Tab Bar**: pick and reorder the bottom tabs in Settings → Tab Bar, like TickTick. Task, Matrix, Calendar, Habit and People by default; Pomodoro and Search can be swapped in.
- **Reminders** as local notifications, at every one of the task's reminders (or, if it has none, at the default reminder from Settings → Sounds & Notifications, before an event's start, or its end with "Use end time for events"), **share to OpenTick** from other apps, light and dark theme.
- **Home screen widgets**, styled after TickTick's: **Tasks** (any smart list, list or tag, with subtasks indented; tap the box to complete, the title to open, + to add, ▾ or ⋮ to pick the list), **Add Task**, **Eisenhower Matrix**, **Month** calendar, **Today Habits** (tap a tile to check in; it fills as a counter goes up) and **Weekly Habits**. Long press → Edit widget (or ⋮) sets the list, the theme (Auto follows dark mode, Light, Dark) and the background opacity. Lists that don't fit get pages (‹ 1/3 ›). Task widgets read the local database, so they work offline and update right away; habit widgets need a server account and show the last habits they loaded when offline.

## Offline first

The app keeps everything in a local database and works fully offline. Changes
are queued and synced when the network is back: on launch, on pull to refresh,
shortly after every change and every 30 minutes in the background. If the same
task changed on both sides, the phone's edit wins for the fields the app edits
(title, description, done, due date, priority, list, tags, pin, reminders, repeat, parent task).

"Use without an account" keeps tasks on the device only. Signing in later uploads them.

Habits, the weight log and People live on the server only: they need a
connection and a server account, like the kanban board. Subscribed calendars
are read-only, but the phone keeps the last copy it loaded (this month and the
next are loaded on launch), marked as offline until it can refresh them. Changes save right away; a check-in shows at once and rolls back
if the server refuses it.

## Servers

The app works with **OpenTick Cloud** (the hosted instance) and **self-hosted** servers:

- Self-hosted servers with local accounts: sign in with username and password, or sign up.
- Any server, including the hosted one (Clerk sign in, Google, Apple), and SSO-only servers: **Sign in with browser**.
  The app opens the server's `/oauth/authorize` page and gets the session back via
  `vikunja-opentick://oauth/callback` (authorization code + PKCE, first-party client `opentick-android`).
  The server needs a web build that knows this client (`web/src/lib/oauthReturn.ts`).

Plain `http://` servers are allowed for home networks, as are user-installed CAs.
Typing an address without a scheme tries `https://` first, then `http://`.

## Building

Requirements: JDK 17 and the Android SDK (platform 35, build tools 35).

```sh
cd android
echo "sdk.dir=$HOME/android-sdk" > local.properties   # or set ANDROID_HOME
./gradlew assembleDebug      # app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease    # app/build/outputs/apk/release/app-release.apk
```

Release builds are signed with `keystore.properties` if present (not committed):

```properties
storeFile=opentick-release.jks
storePassword=...
keyAlias=opentick
keyPassword=...
```

Without it, release builds use the debug key, which is fine for installing on
your own phone. Updates must be signed with the same key as the installed app.

## Releases

The `Desktop release` workflow builds the APK on every push to `main` and
attaches `OpenTick-<version>.apk` to the same GitHub release as the desktop
apps. It signs with the permanent release key from these repository secrets:

| Secret | Value |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | The keystore file, base64 encoded (`base64 -w0 opentick-release.jks`) |
| `ANDROID_KEYSTORE_PASSWORD` | Keystore password |
| `ANDROID_KEY_ALIAS` | Key alias |
| `ANDROID_KEY_PASSWORD` | Key password |

Without them the APK is signed with a throwaway debug key and the workflow
warns. Keep a backup of the keystore: if it's lost, new versions can't update
existing installs. The `versionCode` is the workflow run number, so every
release installs over the previous one.

## Updates

The app updates itself from GitHub releases (`update/Updater.kt`). Signed
releases carry `latest-android.json` (version, APK URL, SHA-256), which the app
reads from `releases/latest/download/latest-android.json`:

- It checks every 6 hours and when the app opens (at most every 6 hours), and from Settings → About → Check for Updates.
- Before installing, it checks the APK's hash, package name, version and that it's signed with the installed app's key.
- With **Install updates automatically** on (default) and Android 12+, updates
  install in the background without a prompt once OpenTick is the app's
  installer of record, i.e. after the first update installed through the app.
  That first update, and every update on Android 8–11, shows a notification
  and Android's install prompt. Android 14+ waits until the app isn't in use;
  Android 12–13 only installs while the app is in the background.
- Installing needs "Install unknown apps" allowed for OpenTick; Android asks the first time.

Debug builds don't check for updates. Releases signed with the debug key have
no feed, so installs never see them.

## Tests

```sh
./gradlew testDebugUnitTest                                        # parser tests
OPENTICK_TEST_SERVER=http://localhost:3456 ./gradlew testDebugUnitTest   # + end-to-end sync
```

Screenshots of the main screens, rendered on the JVM at a phone's size
(1080x2340, 440 dpi, font scale 1.1) with sample data, for comparing the UI
against TickTick:

```sh
./gradlew testDebugUnitTest --tests '*ScreenshotTest*' -Pscreenshots   # app/build/screenshots/*.png
```

This also renders each home screen widget from its real RemoteViews on a
wallpaper-like background (`widget_*.png`). Robolectric ignores rounded
corners from `cornerRadius`; on Android 12 and later they are round.

`FeaturesScreenshotTest` and `HabitsPeopleScreenshotTest` need a running server
(`OPENTICK_SCREENSHOT_SERVER=http://localhost:3456`); see the comment on each for how to run it.
Set `OPENTICK_TEST_HERMES="<url> <key>"` to test the chat too, against a Hermes agent
the server may reach.

The sync tests register throwaway users on the given server, so the server
needs local accounts with registration enabled. Point them at a dev server only.
