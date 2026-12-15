# Mohnish Island

A Dynamic Island-style live activity pill for Android. A small black pill
sits at the top of your screen and shows what is happening right now -
music, charging, calls, timers, navigation, downloads and more. Tap it
and it opens into a card with real controls. Swipe to move between
activities, swipe a card away to dismiss it.

Built with Kotlin and Jetpack Compose. Free and open source - every
feature unlocked, no ads, no account, no tracking.

<!-- Screenshots: add PNGs under docs/screenshots/ and uncomment.
<p align="center">
  <img src="docs/screenshots/pill-music.png" width="240" alt="Music pill">
  <img src="docs/screenshots/card-charging.png" width="240" alt="Charging card">
  <img src="docs/screenshots/settings.png" width="240" alt="Settings">
</p>
-->

## Features

**Live cards** (tap the pill to open, swipe to switch):

- **Music** - album art, play/pause, next/previous, wavy seek bar
- **Charging** - battery level with perimeter arc, real watts/volts,
  temperature, time to full
- **Notifications** - read and reply inline, swipe away; optionally hide
  the phone's own banner so only the island shows. Only fresh messages
  appear; old unread ones are never resurfaced
- **Calls** - answer/decline, end, speaker, mute and hold where the
  phone allows it
- **Navigation** - turn arrow, distance, ETA (Google Maps)
- **Screen recording** - elapsed time with working pause/resume/end
- **Voice recording** - red waveform pill and card
- **Timer & stopwatch** - pause, resume and lap from the island
- **Flashlight** - on/off and brightness levels where supported
- **Bluetooth** - buds, headphones, speaker, watch, keyboard, mouse,
  gamepad and more animate in when they connect
- Volume/brightness, downloads/uploads and other progress, sports
  scores, and a home-screen widget shown as an island card

**Quick alerts** - a brief animated pill, then gone: low battery (the
battery drains inside the pill), Wi-Fi, Bluetooth, airplane mode,
hotspot, VPN, Do Not Disturb, silent/vibrate, unlock, app updated (the
arrow becomes a tick), and more. A new alert replaces the current one
instantly.

**Behaviour:**

- Every collapsed pill is exactly the same size, whatever it shows.
- Status pills (music, charging, recording) stay until the task ends;
  notification pills leave after the display time you choose.
- Live cards dismiss in two steps (swipe, then tap Dismiss) so you
  never lose one by accident. Notification cards swipe away directly.
- Settings follow your phone's light/dark theme on every screen.
- Built to survive reboot and Recents swipe as far as your phone's
  battery manager allows; the app walks you through the settings.

## Install

Requirements: **Android 9 (API 28) or newer.** Developed and tested
mainly on an OPPO phone running ColorOS; other brands should work but
are less tested, and aggressive battery managers may need the in-app
"Keep island running" steps.

There is no Play Store release yet. Install an APK from this project's
Releases page when one is published, or build it yourself below.

## Permissions, in simple words

The island only works if it can see what is happening on your phone and
draw the pill over other apps:

| Permission | Why |
|---|---|
| Display over other apps | Draws the pill |
| Notification access | Shows notifications, music, calls, navigation in the island |
| Accessibility service | Detects torch/recording state, taps recorder controls, keeps the pill alive |
| Bluetooth | Connect/disconnect alerts |
| Modify system settings (optional) | Hides the phone's banner so only the island shows |

**Shizuku (optional, recommended):** a few things Android does not let
normal apps do - hiding phone banners permanently, silent-mode and
brightness overrides, call hold. If you run
[Shizuku](https://shizuku.rikka.app/), grant it once and the app uses it
quietly; everything else works without it, and the app tells you
honestly when a control is unavailable instead of showing a dead button.

## Privacy

Nothing leaves your phone. The app has **no internet permission**, no
analytics and no account. Notification text is shown on your screen and
never logged; the built-in "Share diagnostics" report contains only
structure (counts, states, timings), never message content, names or
numbers.

## Build from source

You need JDK 17 and the Android SDK (API 35).

```bash
git clone https://github.com/<owner>/mohnish-island.git
cd mohnish-island
./gradlew testDebugUnitTest   # unit tests
./gradlew assembleDebug       # debug APK
```

The debug APK lands in `app/build/outputs/apk/debug/`.

Release builds are unsigned unless you provide your own keystore via
environment variables (nothing secret belongs in this repo):

```bash
KEYSTORE_PATH=/path/to/keystore.jks \
KEYSTORE_PASSWORD=... KEY_ALIAS=... KEY_PASSWORD=... \
./gradlew assembleRelease
```

Note: a self-built APK is signed with your key, so it will not install
over an official release APK - uninstall first, or stick to one source.

## Roadmap

- More OEM testing (Samsung, Pixel, Xiaomi)
- Play Store release
- Per-app pill styles and more quick-alert animations

## Contributing

Issues and pull requests are welcome - see
[CONTRIBUTING.md](CONTRIBUTING.md). Please keep UI text simple and
minimal, and never add a button that does not truly work.

## License

[MIT](LICENSE) (c) 2026 Mohnish. Third-party components keep their own
licenses - see [NOTICE](NOTICE).

Mohnish Island is an original, independent project. It is not
affiliated with, endorsed by, or derived from the source code of
Expressive Island, Apple Inc., or any other Dynamic Island product;
"Dynamic Island" is a trademark of Apple Inc.
