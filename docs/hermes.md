# Chat with a Hermes agent

[Hermes](https://hermesagent.com) is an AI agent you run yourself. Connected to
OpenTick, it answers in the AI chat: it reads your tasks, searches the web,
remembers what you tell it, and asks before it changes a task. It works in the
desktop app and in the browser, also on a phone, and in the native Android app
(tap Chat at the top of the drawer).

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

## Give Hermes access to your tasks

Create two tokens under **Settings → AI features → MCP**, one of them read-only,
and add both to Hermes' `config.yaml`:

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
    tools:
      include: [tasks_create, tasks_update]
approvals:
  mode: manual
```

`trust: untrusted` is what makes Hermes ask. Without it, changes happen right
away and OpenTick has nothing to show you. OpenTick allows one call at a time and
has no "always allow".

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
starts a chat when one needs you. It is told to only read. Every look uses your
AI provider.

## Good to know

- One Hermes has one memory. Connect it to one person's account only.
- Your messages go to the AI provider set up in Hermes, together with the tasks it reads.
- A request you don't answer within five minutes is denied.
- Closing the chat doesn't stop an answer. You find it under **Past conversations**.
- Deleting a conversation deletes it in Hermes too, but not what Hermes put into its memory.
- Deleting your account deletes the list of conversations in OpenTick, not the conversations in Hermes.
