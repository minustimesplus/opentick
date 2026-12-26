# Running the hosted instance

The hosted instance is the same server as a self-hosted one, configured with
environment variables:

- **Heroku** runs the Docker image on one Basic dyno.
- **Neon** provides PostgreSQL.
- **S3 or Cloudflare R2** stores attachments and backgrounds, because a dyno's disk is wiped on every restart.
- **Clerk** handles sign up and sign in (email and password, Google, Apple).

The `Desktop release` workflow builds the image and releases it to Heroku on
every push to `main`.

## How sign in works

The login screen runs Clerk's sign in flows in the browser. Once Clerk has a
session, the page sends its session token to `POST /api/v2/auth/clerk`. The
server checks the token against Clerk's signing keys, loads the user's email
and name from Clerk's backend API, creates the user on first sign in, and
returns a regular session. From then on the app works exactly as when self
hosted.

Users are matched to Clerk by their Clerk user id, so changing an email in
Clerk updates it here on the next sign in.

## Environment variables

| Variable | Value |
|---|---|
| `VIKUNJA_SERVICE_PUBLICURL` | `https://<app>.herokuapp.com/` or your domain |
| `VIKUNJA_SERVICE_SECRET` | A long random string. Without it every restart signs everyone out. |
| `VIKUNJA_SERVICE_IPEXTRACTIONMETHOD` | `xff`. Heroku's router passes the visitor's address in `X-Forwarded-For`. Without it everyone shares the router's address, and with it the rate limit for signing in. |
| `VIKUNJA_DATABASE_TYPE` | `postgres` |
| `VIKUNJA_DATABASE_HOST` | Neon host, e.g. `ep-cool-name-123456.us-east-1.aws.neon.tech` |
| `VIKUNJA_DATABASE_USER` | Neon role |
| `VIKUNJA_DATABASE_PASSWORD` | Neon password |
| `VIKUNJA_DATABASE_DATABASE` | `neondb` |
| `VIKUNJA_DATABASE_SSLMODE` | `require` |
| `VIKUNJA_FILES_TYPE` | `s3` |
| `VIKUNJA_FILES_S3_ENDPOINT` | `https://s3.us-east-1.amazonaws.com` or `https://<account>.r2.cloudflarestorage.com` |
| `VIKUNJA_FILES_S3_BUCKET` | Bucket name |
| `VIKUNJA_FILES_S3_REGION` | `us-east-1` (R2: `auto`) |
| `VIKUNJA_FILES_S3_ACCESSKEY` | Access key id |
| `VIKUNJA_FILES_S3_SECRETKEY` | Secret access key |
| `VIKUNJA_AUTH_LOCAL_ENABLED` | `false` |
| `VIKUNJA_AUTH_CLERK_ENABLED` | `true` |
| `VIKUNJA_AUTH_CLERK_PUBLISHABLEKEY` | `pk_live_...` |
| `VIKUNJA_AUTH_CLERK_SECRETKEY` | `sk_live_...` |
| `VIKUNJA_AUTH_CLERK_SOCIALPROVIDERS` | `google apple` (space separated, in display order) |

Heroku sets `PORT` and the server listens on it automatically.

### Email (optional)

Sharing a list by email sends the invitation through the mailer. Without one,
the share dialog still shows the invitation link once, to send by hand.

| Variable | Value |
|---|---|
| `VIKUNJA_MAILER_ENABLED` | `true` |
| `VIKUNJA_MAILER_HOST` | SMTP host, e.g. `smtp.postmarkapp.com` |
| `VIKUNJA_MAILER_PORT` | `587` |
| `VIKUNJA_MAILER_USERNAME` | SMTP user |
| `VIKUNJA_MAILER_PASSWORD` | SMTP password |
| `VIKUNJA_MAILER_FROMEMAIL` | The sender address, e.g. `opentick@yourdomain.com` |

Use Neon's direct connection string, not the `-pooler` one.

#### Reminders by email

With the mailer configured, task reminders also go out by mail, so they reach
you without the app being open. Each user turns them on under *Settings →
Notifications → Email reminders*; on the server they are on by default and can
be switched off with `VIKUNJA_SERVICE_ENABLEEMAILREMINDERS=false`.

A server that was not running when a reminder came due sends it on the next
run, as long as it is less than 12 hours late: a laptop whose lid was closed
overnight delivers the morning's reminders when it wakes, each one once. Older
reminders are skipped rather than replayed, so a server that was off for a day
does not empty yesterday into your inbox.

### Email commands for AI agents (optional)

Agents that can't use MCP, like Instinct, change tasks by emailing a private
address. The server reads one mailbox over IMAP and gives every user an
address in it with a `+tag`, so any mailbox with plus-addressing works, for
example a free Gmail account made for this. Replies telling the agent what
was done go out through the mailer above.

| Variable | Value |
|---|---|
| `VIKUNJA_INBOUNDMAIL_ENABLED` | `true` |
| `VIKUNJA_INBOUNDMAIL_HOST` | IMAP host, e.g. `imap.gmail.com` |
| `VIKUNJA_INBOUNDMAIL_PORT` | `993` |
| `VIKUNJA_INBOUNDMAIL_USERNAME` | The mailbox, e.g. `opentick.inbox@gmail.com` |
| `VIKUNJA_INBOUNDMAIL_PASSWORD` | Its password; for Gmail an app password |
| `VIKUNJA_INBOUNDMAIL_ADDRESS` | The address mail is sent to, usually the same as the username |

For Gmail, turn on 2-step verification for the account, then create an app
password at <https://myaccount.google.com/apppasswords>. IMAP is on by default.

Don't read the mailbox by hand: the server picks up unread mail, so a mail
opened in Gmail first is skipped. Run a single dyno, which is the default
setup; a second one would also read the mailbox (it can't apply a mail twice,
but both would keep a connection open).

Each user then finds their address under *Settings > AI features > Email to
OpenTick*. Sending `help` to it replies with every command.

## Clerk settings

- **Email**: allow sign up with email, require email verification by code, allow password sign in.
- **Username, phone, first and last name**: not required. The login screen does not ask for them.
- **Social connections**: enable the ones listed in `VIKUNJA_AUTH_CLERK_SOCIALPROVIDERS`. In production each needs its own OAuth credentials.
- **Domains**: a production instance needs your own domain, with the DNS records Clerk lists.

## Desktop app

Clerk production instances only accept requests from their own domain. The
desktop app serves the UI from `127.0.0.1`, so it shows a notice instead of
the sign in form for a hosted server. Clerk development keys (`pk_test_...`)
work from the desktop app.

## Sharing lists

List admins invite people from a list's share dialog:

- **By username**: the user joins right away, or gets an invitation to accept if
  they turned off *Settings > Collaborate > Auto accept invites*.
- **By email**: the address gets a link to `/invite/<token>`, valid for 30 days.
  Opening it shows who invited them; after signing in or signing up they join.
  The invitation also appears in the notifications of an account with that
  (verified) address.
- **Join link**: a reusable link for anyone with an account, until it is
  disabled.

The same works on a self-hosted server. The demo and the "use without an
account" mode keep everything in the browser, so they cannot share lists.
