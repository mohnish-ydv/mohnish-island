# Mohnish Island

[![License: MIT](https://img.shields.io/github/license/mohnish-ydv/mohnish-island)](https://github.com/mohnish-ydv/mohnish-island/blob/main/LICENSE)
[![Latest release](https://img.shields.io/github/v/release/mohnish-ydv/mohnish-island)](https://github.com/mohnish-ydv/mohnish-island/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/mohnish-ydv/mohnish-island/total)](https://github.com/mohnish-ydv/mohnish-island/releases/latest) [![Product Hunt](https://api.producthunt.com/widgets/embed-image/v1/featured.svg?post_id=1367297&theme=light)](https://www.producthunt.com/products/mohnish-island)

A Dynamic Island-style live activity pill for Android. A small black pill
sits at the top of your screen and shows what is happening right now -
music, charging, calls, timers, navigation, downloads and more. Tap it
and it opens into a card with real controls. Swipe to move between
activities, swipe a card away to dismiss it.

Built with Kotlin and Jetpack Compose. Free and open source - every
feature unlocked, no ads, no account, no tracking.

Community: [Telegram](https://t.me/mohnishisland) · [Discussion](https://t.me/mohnishislandchat) · [WhatsApp](https://chat.whatsapp.com/KnlAAfdBP76Aja5SGqq4MW)

<p align="center">
  <a href="docs/teaser.mp4"><img src="docs/teaser-poster.jpg" width="270" alt="Watch the Mohnish Island teaser"></a>
</p>

<p align="center"><a href="docs/teaser.mp4">▶ Watch the teaser</a></p>

<p align="center">
  <img src="docs/demo.gif" width="270" alt="Mohnish Island demo">
</p>

<p align="center">
  <img src="docs/screenshots/1.png" width="200" alt="Music, charging and recording cards">
  <img src="docs/screenshots/2.png" width="200" alt="Live activities stacked">
  <img src="docs/screenshots/4.png" width="200" alt="Settings home">
  <img src="docs/screenshots/6.png" width="200" alt="Animated quick alerts">
</p>

<p align="center"><a href="docs/demo.mp4">Watch the demo video</a></p>


## Features

**Live cards** (tap the pill to open, swipe to switch):

- **Music** - album art, play/pause, next/previous, wavy seek bar
- **Charging** - battery level with perimeter arc, live watts/volts,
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

**New in v4.2.40** (15 builds since v4.2.25, in one update):

- **OTP pill** - opens directly with grouped digits, one-tap Copy,
  Delete with Undo, Compact option
- **Long-press toolbox** - customisable control-centre style tiles
- **QR and document scanner** - built in, fully offline
- **Storage and Library** - scans, photos, links, documents, saved
  pins, Bin
- **Pomodoro, timer wheel, countdown** - presets and a date picker
- **Draw tool** - pen, pencil, highlighter, eraser, shapes; save to
  Storage
- **Payment success animation** - off by default, opt-in with a
  disclaimer; depends on bank alerts
- Wider media support, download completion tick, assistant tile,
  redesigned volume and brightness sliders, delivery and rides live
  progress, Maps navigation pill (improving), permission repair
  screen, per-app hide rules, cutout calibration, settings backup
  and restore, animation presets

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

## Download

Requirements: **Android 9 (API 28) or newer.** Developed and tested
mainly on an OPPO phone running ColorOS; other brands should work but
are less tested, and aggressive battery managers may need the in-app
"Keep island running" steps.

There is no Play Store release yet. Download the latest APK from the
[**Releases page**](https://github.com/mohnish-ydv/mohnish-island/releases/latest)
and install it, or build it yourself below. The APK is about 9.3 MB
now because the QR and document scanner is built in and works offline.

Get it on Obtainium: add https://github.com/mohnish-ydv/mohnish-island in the Obtainium app for automatic update notifications.

F-Droid: add the Mohnish Island repository (https://mohnish-ydv.github.io/mohnish-island-fdroid/repo) in the F-Droid app to install and get automatic updates. Add-repo page with QR code: https://mohnish-ydv.github.io/mohnish-island-fdroid/ . This is the project's own repository, it is not in the F-Droid main repo yet.

<a href="https://www.openapk.net/mohnish-island/com.mohnish.island/"><img src="https://www.openapk.net/images/openapk-badge.png" height="82" alt="OpenAPK.net"></a>

> **Upgrading from an older build?** From **v4.2.12** onward, official
> releases are signed with the project's release key. If you installed
> an older debug-signed build (v4.2.11 or earlier), Android will not
> install the new release over it: **uninstall the old app once**, then
> install v4.2.12. After that, updates install normally.

### Auto-updates with Obtainium

[Obtainium](https://github.com/ImranR98/Obtainium) can watch this
repository and notify you (or update automatically) whenever a new
release is published:

[![Add to Obtainium](https://img.shields.io/badge/Add_to_Obtainium-6750A3?style=for-the-badge)](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/mohnish-ydv/mohnish-island)

Or add it manually:

1. Install Obtainium, then open **Add App**.
2. Paste this repository URL:
   `https://github.com/mohnish-ydv/mohnish-island`
3. Tap **Add**, then install Mohnish Island from Obtainium.

Obtainium then checks GitHub Releases for new versions. The same
one-time uninstall note above applies if you are coming from an older
debug-signed build.

## Updating

Always install the latest release: https://github.com/mohnish-ydv/mohnish-island/releases/latest

Older versions may contain bugs that are already fixed. Mohnish Island has no INTERNET permission, so it cannot check for updates by itself. Three easy ways to stay current:

- Obtainium: install Obtainium, tap Add App, paste https://github.com/mohnish-ydv/mohnish-island and you will get a notification whenever a new release is published.
- F-Droid: add the project's own repository, https://mohnish-ydv.github.io/mohnish-island-fdroid/repo , in the F-Droid app to install and get automatic updates. Add-repo page with QR code: https://mohnish-ydv.github.io/mohnish-island-fdroid/ . It is not in the F-Droid main repo yet.
- GitHub: watch this repository (Watch > Custom > Releases) to get release emails.

Installing a newer APK over the old one keeps your settings.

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
| Camera (new in v4.2.40) | Used only by the built-in QR/document scanner while you scan |
| Receive SMS (new in v4.2.40, optional toggle) | Powers the optional "Read SMS for OTP" toggle for the OTP pill; with no INTERNET permission, codes never leave your phone |
| Set alarm (new in v4.2.40) | Timers and alarms |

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
git clone https://github.com/mohnish-ydv/mohnish-island.git
cd mohnish-island
./gradlew testDebugUnitTest   # unit tests
./gradlew assembleDebug       # debug APK
```

The debug APK lands in `app/build/outputs/apk/debug/`.

Official releases from v4.2.12 onward are signed with the project's
release key. A release build you make yourself is unsigned unless you
provide your own keystore via environment variables (nothing secret
belongs in this repo):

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
