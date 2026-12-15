# Mohnish Island

A Dynamic Island–style live activity pill for Android. A small black pill
sits at the top of your screen and shows what is happening right now —
music, charging, calls, timers, downloads and more. Tap it and it opens
into a card with controls. Swipe to move between activities.

Built with Kotlin and Jetpack Compose. Personal project, still in
active development.

<!-- TODO(owner): add screenshots, then uncomment
<p align="center">
  <img src="docs/screenshots/pill-music.png" width="240" alt="Music pill">
  <img src="docs/screenshots/card-charging.png" width="240" alt="Charging card">
  <img src="docs/screenshots/card-notifications.png" width="240" alt="Notification cards">
</p>
-->
_Screenshots coming soon — see `docs/screenshots/`._

## Features

**Live cards** (tap the pill to open, swipe to switch):

- Music — album art, play/pause, next/previous, seek bar
- Charging — battery level, charging speed, time to full
- Notifications — read, reply inline, swipe away; optionally hide the
  phone's own banner so only the island shows
- Calls, navigation, sports scores, voice recorder
- Timer and stopwatch — pause, resume and lap from the island
- Flashlight — on/off and brightness where the phone supports levels
- Volume and brightness sliders
- Downloads, uploads and other progress (orders, file transfers)
- A home-screen widget, shown as an island card

**Small alerts** (brief pill, then gone): low battery, Wi-Fi and
Bluetooth connect/disconnect, headphones, airplane mode, hotspot, VPN,
Do Not Disturb, dark theme, auto-rotate, silent/vibrate/sound profile,
USB connected, phone unlocked, app updated.

**Behaviour:**

- Status pills (music, charging, downloads) stay until the task ends.
  Notification pills go away after the display time you choose.
- Built to survive: restarts itself after reboot and after being
  swiped from Recents, as far as your phone's battery manager allows.

## Install

There is no Play Store release yet. Build it yourself (below) or install
an APK from the project's releases page when one is published.

Requirements: Android 9 (API 28) or newer. Developed and tested mainly
on an OPPO phone running ColorOS; other brands should work but are
less tested, and aggressive battery managers may need the in-app
"Keep island running" steps.

## Permissions, in simple words

The app only works if it can see what is happening on your phone and
draw the pill over other apps. Nothing you do leaves your phone — the
app makes no network calls.

| Permission | Why it is needed |
|---|---|
| Display over other apps | Draws the pill on top of other apps. |
| Notification access | Reads notifications so they can show in the island, and powers call, navigation, sports and progress cards. |
| Accessibility service | Draws the island smoothly, keeps the timer card in sync, and takes screenshots only when you tap that button. It does not read your screen content for anything else. |
| Notifications (post) | Shows its own small "island is running" notification, which Android requires for a foreground service. |
| Ignore battery optimisation | Stops the phone from killing the island in the background. |
| Start on boot | Brings the island back after you restart your phone. |
| Bluetooth | Shows headphone/device connected alerts. |
| Wi-Fi / network state | Shows Wi-Fi and VPN connected alerts. |
| Modify system settings | Lets the volume and brightness sliders actually change volume and brightness. |
| Exact alarms | Wakes the island at the right moment for timers. |
| Vibrate | Small haptic feedback when you tap the pill. |
| Query all packages | Shows the correct app name and icon on notification cards. |
| Internet | Declared but not used to send or receive data; the app has no network code. |

**Optional, for two extra features:**

- **Hide phone banners** needs one extra grant so the island can turn
  off Android's heads-up banners (and turn them back on when you
  switch the feature off). Either connect [Shizuku](https://shizuku.rikka.app/)
  once, or run this one ADB command from a computer:

  ```
  adb shell pm grant com.mohnish.island android.permission.WRITE_SECURE_SETTINGS
  ```

- **Shizuku** (optional) also enables true silent mode and a couple of
  brightness/flashlight controls that normal apps cannot reach.
  Everything else works without it.

## Build from source

You need JDK 17 and the Android SDK (platform 35). Android Studio
works, or use the command line:

```bash
git clone <this-repo-url>
cd mohnish-island
./gradlew assembleDebug
```

The APK is created at `app/build/outputs/apk/debug/`.
Install it with `./gradlew installDebug` or `adb install <apk>`.

Run the unit tests with:

```bash
./gradlew testDebugUnitTest
```

Release builds (`./gradlew assembleRelease`) are minified but **not
signed** — no signing key is committed to this repo. Add your own
keystore and signing config locally before distributing a release APK.

## Project layout

Single-module Android app (`app/`), package `com.mohnish.island`.

- `OverlayController.kt` — the two overlay windows and all gestures
- `IslandState.kt` / `Logic.kt` — card stack, ordering and pure logic
  (unit-tested in `app/src/test/`)
- `IslandCards.kt` / `IslandPill.kt` — card and pill UI
- `Sources.kt` / `CapsuleHub.kt` / `MediaSource.kt` — live data sources
  (charging, flashlight, volume, music, system events)
- `GravlNotificationListenerService.kt` — notification cards
- `SettingsUi.kt` — the settings app
- `DiagLog.kt` — on-device diagnostic log ("Share diagnostics" in
  settings). It records event types and counts only — never message
  content — and stays on your phone unless you share it yourself.

## Status

Honest status: this is a personal project under active development,
currently around version 4.2.x. It is used daily on the developer's
phone, but it is not finished or polished for every device. Expect
rough edges on brands other than OPPO/ColorOS, and expect some
features (flashlight levels, banner hiding) to depend on what your
phone allows. Bug reports with the in-app diagnostics attached help a
lot.

## License

MIT — see [LICENSE](LICENSE). Third-party components (Plus Jakarta
Sans font, Material Symbols icons, Shizuku API, AndroidX/Compose) keep
their own licenses; see [NOTICE](NOTICE).
