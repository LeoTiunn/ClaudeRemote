# LOG

Newest first. Format: `## YYYY-MM-DD · <device> · <title>`, then bullets with commit shas.

## 2026-12-22 · KGTEH2HXKQ · v10.0.1: choose the Mac in the chat dropdown
- Leo asked to choose the server separately and never mix them. The dropdown grouped by project key, which is the same on every Mac, so one repo's sessions from several Macs were listed together (d6816e5).
- Decided: no "All" in the dropdown, on purpose. It opens on the current session's Mac each time; picking a Mac only changes the list, and tapping a session switches. Only online Macs with sessions are listed, and with one Mac the chooser is hidden.
- Not changed: the full session list (also the tablet sidebar) keeps its device chips, including "All".
- Code: `onOneDevice()` in `HubModels.kt`, `pickedDevice` in `ChatScreen.kt`; tests in `DeviceSessionsTest.kt`.
- CI passed and the release has the APK. Leo checked it on the Pixel: "look good".

## 2026-12-22 · KGTEH2HXKQ · v10.0.0: the webmux hub replaces SSH
- The app now connects only to the hub (90cee1b); the rules are in CLAUDE.md. Hub and API changes belong to the webmux repo.
- The first CI run failed because the Android SDK setup asked for the `tools` package, which Google removed; fixed in 934daf9.
- A phone without the app needs the APK from the GitHub release page first. Settings → App Update works only after that.
- Leo confirmed typing, scrolling, Wi-Fi to mobile data reconnect, and upload on the Pixel 10.
