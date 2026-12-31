# OpenTick blocker

`opentick-blockerd` blocks apps and websites on Linux for the Blocker view of
the desktop app. It is a small root service with no dependencies outside Go's
standard library.

## How it blocks

- **Apps**: the kernel asks the service before a blocked program starts
  (fanotify), and the answer is no. Copies that are already open get 10
  seconds, are asked to quit, and are killed 5 seconds later if they don't.
- **Websites**: a marked section in `/etc/hosts` covers the site, its usual
  subdomains and related names. Secure DNS would skip that file, so the
  owner's account cannot reach the well-known secure DNS servers meanwhile
  (nftables), and browsers fall back to the normal lookup. Open connections
  are dropped once.

## Locks

A list can need a wait, a restart, random characters, a password, or simply
the end of its time; several apply together. The service decides, never the
app. While a locked list is on it can only be extended. Changing the clock
moves the end along with it. After a restart, nothing ends until the network
has confirmed the clock, or 10 minutes have passed.

## Security

The app sends one JSON line per connection to
`/run/opentick-blocker/control.sock`. The model is that anything running in
the owner's account may do that, and must gain nothing by it:

- Only the owner's account (and root) can connect, checked by file mode and by
  the kernel's peer credentials.
- Requests never contain commands, and paths in them are only compared with
  running programs, never written to or read. Websites must be plain
  hostnames.
- Only the owner's processes are closed. Programs the session depends on
  (`sudo`, shells, the desktop, setuid programs, OpenTick) are refused, both
  when saving and on the real file when blocking. Below `/usr`, only programs
  with an entry in the applications menu can be blocked at all.
- The unit drops every capability it does not need, mounts the system
  read-only except `/etc` and its state, and has no network access beyond the
  local DNS stub.
- `install` runs through `pkexec`, only from a place that only root can write
  to. That is why the AppImage cannot install it.

## Limits

- Anybody who can use `sudo` can remove all of it. It is a commitment device,
  not parental control.
- A program copied somewhere else is not recognised.
- Programs started under other user IDs, such as rootless containers, are not
  recognised either.
- VPNs, proxies, Tor and unknown secure DNS servers get around website blocks.
- `/etc/hosts` has no wildcards: unusual subdomains need their own line. It
  applies to every account on the computer.

## Locked out?

There is no reset for a forgotten password. This removes the helper with all lists:

```sh
sudo systemctl stop opentick-blocker
sudo rm /var/lib/opentick-blocker/state.json
sudo /usr/lib/opentick-blocker/opentick-blockerd uninstall
```

## Development

```sh
go test ./...
go build -o opentick-blockerd . && sudo ./opentick-blockerd install
```

Bump `Version` in `main.go` with every change, or installed helpers are not
offered the update.
