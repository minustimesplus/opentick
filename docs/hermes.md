# Chat with a Hermes agent

[Hermes](https://hermesagent.com) is an AI agent you run yourself. Connected to
OpenTick, it answers in the AI chat: it reads your tasks, searches the web,
remembers what you tell it, and asks before it changes a task. It works in the
desktop app, in the browser and in the Android app.

The chat is off until you set it up, in two steps.

## 1. Allow the connection on the server

OpenTick's server talks to Hermes, not your browser. It only connects to
addresses you list, so nobody can use it to reach other machines on your
network:

| Variable | Value |
|---|---|
| `VIKUNJA_AGENTS_HERMESHOSTS` | `hermes:8642` (several are separated by commas) |

This is the host and port as OpenTick's server sees them. When both run in
Docker, put them on the same network and use the container's name. Restart
OpenTick afterwards. Without this setting, Hermes does not appear in the
settings at all.

Hermes needs its API server turned on:

```yaml
environment:
  API_SERVER_ENABLED: "true"
  API_SERVER_HOST: 0.0.0.0
  API_SERVER_KEY: a long random string
```

Don't publish port 8642. Whoever has the key can use everything Hermes can.

## 2. Connect it to your account

Open **Settings → AI features → Hermes**, enter the address
(`http://hermes:8642`) and the `API_SERVER_KEY`, and press **Connect**. OpenTick
tries the connection first and says what is wrong if it fails. The key is stored
on the server and never shown again.

With a Gemini key in the desktop app as well, the chat lets you choose who
answers.

## Give Hermes access to OpenTick

Hermes can do what you do in the app: tasks and lists, people (search, add,
edit, notes, groups, tags), habits and check-ins, countdowns, focus sessions,
weight, subscribed calendars, the trash and list invitations. Create two tokens
under **Settings → AI features → MCP**, one **Read only** and one **Changes
only**, and add both to Hermes' `config.yaml`:

```yaml
mcp_servers:
  opentick_read:
    url: http://opentick:3456/api/v2/mcp
    headers:
      Authorization: "Bearer ${OPENTICK_READ_TOKEN}"
  opentick_write:
    url: http://opentick:3456/api/v2/mcp
    headers:
      Authorization: "Bearer ${OPENTICK_WRITE_TOKEN}"
    trust: untrusted
approvals:
  mode: manual
```

The first token can only look, so Hermes reads without asking. The second can
only change things, and `trust: untrusted` makes Hermes ask before each of its
calls. Without it, changes happen right away and OpenTick has nothing to show
you. OpenTick allows one call at a time and has no "always allow".

Tokens made before this version see less: a read-only one can't search your
people, and the old setup only allowed creating and editing tasks. Create both
again and remove `tools: include` from `opentick_write`.

The same tools work from a terminal with `otk`, which talks to
the same MCP server (`otk tools` lists them; see [MCP and CLI](mcp-and-cli.md)).

Hermes can't do two things that run in the desktop app on your computer:
reading LinkedIn profiles (a person it adds with a LinkedIn URL is read when you
ask there) and the app blocker. It also has no access to your password, sign-in,
API tokens, webhooks, public share links or admin settings, and it deletes one
thing at a time: no bulk deletes, no emptying the trash.

## Email and other apps

Apps you connect in Hermes (`hermes connectors connect gmail`, or in its web
app) work in the chat too, once Hermes may use them there:

```yaml
platform_toolsets:
  api_server: [web, memory, session_search, connections, opentick_read, opentick_write]
tools:
  tool_search:
    enabled: "on"
```

OpenTick's approval card only covers tasks. What Hermes may do in the other apps
is up to Hermes: say it in its `SOUL.md`, and turn off actions you never want,
such as sending email, in the connector settings of your Nous account.

With **Ask me about new email** in OpenTick's settings, Hermes looks through new
Gmail messages every half hour between 7:00 and 22:00 (the server's time) and
writes to you in the chat when one needs you. It is told to only read. Every look
uses your AI provider.

## Continue in Telegram, WhatsApp and others

The chat in OpenTick is one lasting conversation, and it needs no messenger. If
you want to reach it from one as well, the OpenTick plugin for Hermes connects a
private chat on any platform the Hermes gateway supports. Both sides then share
the messages, the memory and the tools. It was tested with Hermes 1.1.1 and a
simulated Telegram; the other platforms use the same path.

1. Set up the platform in Hermes (`hermes gateway setup`; for Telegram you create
   a bot with @BotFather first), and allow only yourself to use it. Check that it
   answers you.
2. Copy [integrations/hermes/opentick](../integrations/hermes/opentick) to
   `plugins/opentick` in Hermes' data folder and turn it on in `config.yaml`:

   ```yaml
   plugins:
     enabled: [opentick] # keep the ones already there
   ```
3. In OpenTick, open **Settings → AI features → Hermes** and copy the
   conversation ID. Set these in Hermes' environment, where `API_SERVER_KEY`
   already is, and restart Hermes:

   | Variable | Value |
   |---|---|
   | `OPENTICK_CONVERSATION` | the conversation ID |
   | `OPENTICK_CHATS` | `telegram:123456789`, your platform and user ID there (several are separated by commas) |

Everyone in `OPENTICK_CHATS` can read and write your conversation and approve
changes to your tasks, so list only your own accounts. Groups and other people's
chats keep working as before, apart from OpenTick.

- When Hermes wants to change a task, it asks in the chat where you wrote. In a messenger, answer yes or no.
- Messages you send in OpenTick don't appear in the messenger, and neither do questions about new email. Hermes knows them there all the same. OpenTick shows both sides.
- Only text is passed on, not pictures or files.
- Commands such as `/new` don't reach the shared conversation.
- If you delete the conversation in OpenTick, the next one has a new ID.

## On Android

Once Hermes is connected (step 2, on the web), the Android app offers the chat
as **Hermes** in the list drawer, as a tab you can add under **Settings → Tab
Bar**, and as **Ask Hermes** in a task's menu. It is the same lasting
conversation, with the same approval cards, past conversations and dictation.
When Hermes writes on its own, for example about new email, the phone shows a
notification; it notices with the background sync, so within about half an
hour. Plan my day and Gemini stay on the web and desktop apps.

## Good to know

- One Hermes has one memory. Connect it to one person's account only.
- Your messages go to the AI provider set up in Hermes, together with the tasks it reads.
- A request you don't answer within five minutes is denied.
- Closing the chat doesn't stop an answer. It is there when you come back.
- Deleting a conversation deletes it in Hermes too, but not what Hermes put into its memory.
- Deleting your account deletes the list of conversations in OpenTick, not the conversations in Hermes.
