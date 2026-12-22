# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

Native Android app (Kotlin + Jetpack Compose) for the webmux hub: every Mac's tmux/Claude
sessions in one list, with a native terminal. iOS uses the hub in the browser; the app in
`ios/` is the older SSH client and is not maintained with this one.

```
Android app ──HTTPS / WebSocket──> webmux hub (NAS) <──WebSocket── webmux on each Mac ── tmux
```

The app connects to the hub and nothing else. No SSH, no per-Mac addresses, no shell
commands: anything it needs from a Mac must be an operation the hub offers. The hub lives in
the webmux repo (`webmux_hub.py`; API notes in its README under "Hub").

## Modules

| Module | What |
|---|---|
| `core/core/hub` | `HubClient` (sign-in, lists, open/close, upload, terminal socket), `HubStore` (encrypted address + session), models. Tests here. |
| `core/core/ui` | Theme, status dot, tablet layout |
| `features/features/session` | Session list: devices, projects, sessions |
| `features/features/chat` | Terminal screen; `NativeTerminalHolder` joins the socket to Termux's emulator |
| `features/features/settings` | Hub sign-in, appearance, app updater |
| `terminal-emulator`, `terminal-view` | Termux; ours: `RemoteTerminalSession` |

## Rules

- Session ids are `<device>/<tmux name>`. A project key is the same on every Mac that has the repo.
- The password is never stored. The hub's session cookie is, encrypted. A 401 means sign in again.
- Redirects are never followed, so the cookie cannot leave the hub.
- `RemoteTerminalSession.receive()` blocks when the emulator is behind. Keep it that way: it is
  the backpressure that stops a fast pane from filling memory.
- `HubException` is an answer (do not retry). Any other `IOException` is an outage (retry).
- Closing asks first, and asks again if Claude is busy. Never kill a tmux session.

## Build and release

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
./gradlew assembleDebug testDebugUnitTest
```

Every push to `main` makes CI publish `v<versionName>` with the APK, and phones install it from
Settings → App Update. So bump `versionCode` and `versionName` in `app/build.gradle.kts`, and
treat a push to `main` as a release. The repo must stay public for the updater, and
`debug.keystore` must not change, or updates stop installing.
