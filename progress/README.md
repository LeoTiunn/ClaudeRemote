# progress

Shared work state for this repo across devices and sessions. `NOW.md` is the board (one screen); `LOG.md` is the dated log, newest first. This repo is public: never write secrets, the hub address, or where credentials live.

Put `[skip ci]` in the message of a progress-only commit. Without it, CI rebuilds the app and replaces the APK on the current release.

Device tag: use a plain name such as `Mac mini`, not the output of `scutil --get ComputerName`, which can look like a serial number.
