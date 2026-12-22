# ClaudeRemote

Remote access to Claude CLI via tmux sessions.

```
ClaudeRemote/
├── server/      # Server-side tmux+Claude session scripts
├── client/      # Client-side scripts (TBD)
└── android/     # Android app (Kotlin + Jetpack Compose)
```

## Server Scripts (`server/bin/`)

Session management commands that mirror Claude CLI aliases but wrap them in tmux. All commands share the same session-finding logic:

1. `tcx podz` — exact match active tmux session "podz" → attach
2. No match — lists all active sessions + fuzzy project matches under `~/Developer`
3. User picks an existing session or creates a new one with the appropriate Claude command

### Commands

| Command | Claude command in new session |
|---------|-------------------------------|
| `tc`    | `claude` |
| `tcx`   | `claude --dangerously-skip-permissions` |
| `tcc`   | `claude --continue` |
| `tccx`  | `claude --continue --dangerously-skip-permissions` |
| `tcr`   | `claude --resume` |
| `tcrx`  | `claude --resume --dangerously-skip-permissions` |

### Naming Convention

Prefix `t` = tmux-wrapped version of the corresponding Claude alias:

```
c   → tc       cx  → tcx
cc  → tcc      ccx → tccx
cr  → tcr      crx → tcrx
```

### Installation

Copy scripts to a directory in your PATH:

```bash
cp server/bin/* ~/bin/
```

## Client Scripts (`client/bin/`)

Same `tc*` commands but from a local Mac, connecting to the remote server via SSH.

Uses `sshpass` + macOS Keychain for passwordless SSH, then calls the server-side scripts over an interactive TTY.

| Command | Description |
|---------|-------------|
| `tc [project]` | New claude session |
| `tcx [project]` | New session, auto-approve permissions |
| `tcc [project]` | Continue last conversation |
| `tccx [project]` | Continue, auto-approve |
| `tcr [project]` | Resume (pick conversation) |
| `tcrx [project]` | Resume, auto-approve |

### Installation

```bash
cp client/bin/* ~/.local/bin/
```

See [`client/README.md`](client/README.md) for full setup (sshpass, Keychain).

## Android App

One connection: the [webmux](https://github.com/LeoTiunn/webmux) hub on the NAS. The hub
reaches the Macs, so the app needs no SSH, no host list and no VPN.

- Every Mac's sessions, grouped by project; Macs that are off are greyed out
- Open, continue, start and close sessions
- Native terminal, voice input, file attachments
- Reconnects by itself when the phone changes networks
- Settings → App Update installs the latest GitHub release (published by CI on every push
  to `main`)

Sign in once with the hub address, username, password and 6-digit code. The app keeps only
the session, encrypted; not the password. The hub needs a certificate the phone trusts: a
public one, or webmux's own CA installed on the phone.

```bash
./gradlew assembleDebug testDebugUnitTest
```

Kotlin, Jetpack Compose, OkHttp, Termux terminal view, Hilt.

**iOS:** open the hub in Safari and use Share → Add to Home Screen.
