# Optimisation + UI Audit — v4.2.77 candidate

Date: 2026-12-27 · Base: v4.2.76 (vc503) in `mohnish-island-merge`
Scope: audit only + one new module (`StandbyCalendarClean.kt` + tests).
**No existing file was edited by this audit.** Every fix below is a
coordinator decision. Rule applied throughout: no saving that
sacrifices a feature, animation quality, or a locked rule.

Measured on `app/build/outputs/apk/release/app-release.apk`
(arm64, 20,404,049 bytes = 20.4 MB, 1,021 zip entries) and the
R8 mapping. Estimates are labelled *(est.)*; everything else is
measured.

---

## 1. APK size drivers (measured)

| Part | Size in APK | Share | Notes |
|---|---:|---:|---|
| `classes.dex` | 6.65 MB | 33% | single dex, R8 minified |
| `lib/arm64-v8a/libmlkit_google_ocr_pipeline.so` | 4.20 MB | 21% | Screen Sense OCR, raw 10.55 MB |
| `lib/arm64-v8a/libbarhopper_v3.so` | 2.01 MB | 10% | QR/barcode, raw 4.72 MB |
| Piku frames `assets/piku_*` (469 webp) | 2.83 MB | 14% | 680×168 (413) + 340×84 (56), zero duplicate frames |
| ML Kit models `assets/mlkit*` | 2.66 MB | 13% | OCR 1.82 + barcode 0.84 |
| `resources.arsc` | 0.47 MB | 2% | mostly library resources/locales |
| `res/` (fonts dominate) | 0.42 MB | 2% | Plus Jakarta ×4 ≈ 0.23 MB in-APK |

**ML Kit total (native + models) = 8.87 MB, 43% of the APK.**
That is the price of the locked promises: bundled/offline OCR +
QR, no INTERNET, works first-tap without Play services. It is
not waste; it is the feature. Any cut here is a feature cut and
needs an owner decision (see §4.3).

Universal APK additionally carries armeabi-v7a ML Kit natives
*(est. +5–6 MB)* — already handled correctly by shipping arm64 +
universal side by side; keep doing exactly that.

### Dex composition (R8 mapping, 9,099 classes)

| Package | Classes | Verdict |
|---|---:|---|
| `com.google.android.*` (ML Kit/GMS/CameraX deps) | 2,830 | feature cost, see above |
| `com.mohnish.island` (own code) | 1,532 | 105 files, 114,565 lines |
| Compose ui+foundation+runtime+material3+animation | 2,586 | the UI toolkit; unavoidable, well-shrunk |
| CameraX core/camera2/view | 564 | scanner; needed |
| `com.google.mlkit` + `com.google.zxing` | 211 | ZXing is the QR fallback ladder — keep |
| appcompat + emoji2 (transitive) | ~179 | no direct imports in own code — candidate §4.4 |
| Kyant backdrop/shapes | 38 | liquid glass; tiny |
| Firebase encoders/transport (ML Kit transitive) | 36 | dead-ish weight, R8 already shrinks hard |

Own-code concentration: `IslandCards.kt` 11,888 lines,
`Logic.kt` 6,670, `OverlayController.kt` 6,343,
`SettingsUi.kt` 4,740, `GravlNotificationListenerService.kt`
4,447, `NotesHud.kt` 4,325. Size risk is not lines, it is
recomposition scope (§3) and reviewability.

Dependencies (`app/build.gradle.kts`): Compose BOM 2025.01.00,
core-ktx, activity-compose, lifecycle, profileinstaller,
material3, **material-icons-core**, Shizuku api+provider,
Kyant backdrop+shapes, ML Kit barcode/OCR/Devanagari,
ZXing core, GMS document scanner stub, CameraX ×4.
Release already: `isMinifyEnabled`, `isShrinkResources`,
legacy JNI packaging (compresses .so), x86 natives excluded,
proguard keep rules minimal (3 lines, ShellService only) — good.

**Finding:** `material-icons-core` has **zero usages** in own
source (`Icons.` / `material.icons` grep = empty; own glyphs in
`IslandIcons.kt`/`NavGlyphs.kt` do the work). R8 strips most of
it, so the saving is small, but the dependency is pure risk
surface. Remove it (§4.1).

---

## 2. Battery hotspots (ranked)

Already good — do not regress: idle pill minute-aligned tick
(`IslandPill.kt:486`), pet clock tiered 16/33/66/250ms with one
shared ticker (`IdlePet.kt:500`), nav sweep 15s self-stopping
(`GravlNotificationListenerService.kt:3834`), service verify
60s (`IslandService.kt:68`), watchdog job 15min
(`IslandService.kt:604`), burn-in drift 60s
(`OverlayController.kt:3380`), DiagLog async bounded writer
(`DiagLog.kt:41`), **no WakeLock anywhere**.

| # | Hotspot | Where | Fix (no quality loss) |
|---|---|---|---|
| B1 | LiveMirror sync every **1s** while enabled, even when nothing changed | `Features442.kt:112` | Drive from `IslandState` change + 5s safety tick; skip notification repost when key/percent unchanged (already tracks `lastKey` — extend to percent). Biggest always-on win. |
| B2 | Many independent 500ms `TickAlign` loops (clock/timer/pomodoro pills + cards) | `IslandCards.kt:2436,3123,3250,5053`, `IslandPill.kt:960,1075,1124,1150,1182` | One shared ticker hub (PetClockHub pattern). Digits need 1s; only stopwatch needs sub-second. Halves wakeups, same digits. |
| B3 | 19 `rememberInfiniteTransition` sites | `IslandWidgets.kt:114,609`, `MotionUi.kt:258`, `SenseScanUi.kt:370,437,621`, `Scanner.kt:1803,2329`, `OverlayController.kt:2971,4690`, `IslandPill.kt:1906`, `MessageCallUi.kt:141`, `ToolboxSettings.kt:1206` | Verify each is composed only while visible (scan/pulse ones are fine); liquid/pulse must stop when overlay hidden or screen off. Add a visibility gate audit test. |
| B4 | Liquid-glass backdrop blur during scroll/nav | `LiquidGlass.kt` (57 blur refs, only file) | Freeze backdrop snapshot while scrolling fast / when page static; blur is GPU-per-frame. Keep the look, drop redundant frames. |
| B5 | Pet frame decode on demand | `PikuPet.kt:710` `loadFrame` | Bounded LRU of decoded frames per active story (e.g. 24 frames); decode once per loop, not per play. Memory-capped, same frames. |
| B6 | Overlay root recomposition scope | `OverlayController.kt:329` (6,343 lines) | Extend the existing quantised-`derivedStateOf` pattern (IME inset fix) to state reads at root; read narrow slices in leaves. |
| B7 | PetClockHub non-owner claim poll 200ms | `IdlePet.kt:517` | Only while subscribers exist (already true); raise to 500ms — ownership handover latency is invisible. |
| B8 | ChargingLock 200ms loop | `V452.kt:464` | Short-lived (2.5s), fine. StandBy (new) ticks 1/min instead. |
| B9 | Accessibility event volume | `ExpressiveIslandAccessibilityService.kt` (1,678 lines) | Keep event-type filter tight; already the design — regression-test it, don't widen for new features. Calendar/StandBy must NOT add a11y polling. |

StandBy itself is battery-negative vs a lit lock screen: true
black OLED, `screenBright=false`, one wakeup/minute, static
ring. Calendar pill: one scheduled boundary wakeup
(`refreshDelayMs`), no polling, no content observer needed if
the 15-min cap is accepted.

---

## 3. Screen-by-screen clutter audit (ranked)

Universal rule: minimalist, no unnecessary text. Ranked by
clutter × how often users see it. "Fix" = coordinator edit.

| # | Screen | Where | Problem | Minimalist fix |
|---|---|---|---|---|
| U1 | Notifications | `SettingsUi.kt:3508` | Densest page: 10 rows, 17 texts, banner-repair paragraphs, grant command, two warning blocks | Keep rows; move banner-repair prose + grant command into the repair popup (important = popup rule); warnings collapse to one line each with tap-to-expand. |
| U2 | Features (SupportedApps) | `SettingsUi.kt:2741` | 13 rows + reorder hint + per-feature state text; long scroll | Group headers already exist; drop "Long-press a row to reorder" after first reorder (one-time hint); state text only when off/broken. |
| U3 | Setup / Permissions | `SettingsUi.kt:1585` | 14 rows, "Checking…" states, why-accessibility detour | Needed vs Optional split exists; hide granted rows behind "All set ✓" summary once complete — setup should shrink as it succeeds. |
| U4 | Home | `SettingsUi.kt:2182` | Status card + 6 nav rows + pet line + kill switch competing | Status card one line when healthy (subtitle only with news — pattern exists at :228, apply everywhere); pet line merges into Features row subtitle. |
| U5 | Toolbox tab | `ToolboxSettings.kt:451` | 13 texts around the grid; add-tool/edit chrome | Icon-first grid is right; move edit hints into the Add sheet (`:1338`), keep tab = grid + one button. |
| U6 | Library | `ToolboxSettings.kt:341,1993` | Two library surfaces (tab + page), 13 texts | One surface: tab IS the page; delete the duplicate entry path, keep content. |
| U7 | QR editor | `QrStudioUi.kt:1828` | 6 rows, 13 texts, categories sheet `:835` | Preview-first (already); collapse payload fields behind type picker; library page `:1009` 19 texts → grid + search only. |
| U8 | Notes HUD | `NotesHud.kt:196` + 8 sheets (`:3300`–`:4175`) | Sheet sprawl: format/add/reminder/find/smart/settings/voice/pin | Merge Find into Smart sheet; Settings sheet rows into Format sheet footer. Fewer sheets, same tools. Draw-in-Notes and distinct icons stay. |
| U9 | Capsule / Quick alerts | `SettingsUi.kt:3997` | Preview + duration chips + toggles stacked | Preview auto-closes 5s (locked); keep, but one section header max. |
| U10 | Calibration (+profiles) | `SettingsUi.kt:4160,4264` | 4 profile pages, 6 texts on profile page | One page, profile segmented control; sliders only. |
| U11 | Advanced | `SettingsUi.kt:2606` | Burn-in level chips + misc toggles = junk drawer risk | Burn-in = one switch (level auto); anything user-facing moves to its feature page. StandBy/Clean toggles must NOT land here — Appearance/Features respectively. |
| U12 | Sense Scan page | `SenseScanPage.kt:40` | 4 rows for an inbuilt feature | Locked: on/off in Features only, no Home button. Page = toggle + one-line status; nothing more. |
| U13 | Help / Communities | `SettingsUi.kt:2072,2041` | Text pages | One "Join communities" button (locked); FAQ collapsed rows, no paragraphs. |
| U14 | Shortcuts / Action picker | `SettingsUi.kt:3358,3485` | Picker depth | Single/long-press as two rows on one page; picker = list only. |
| U15 | Bluetooth / Progress apps / App picker | `SettingsUi.kt:4415,4523,4597` | List pages with explanatory text | Lists speak for themselves; subtitle only on empty state. |
| U16 | Countdown / Pomodoro presets | `ToolboxSettings.kt:1525,2708` | 12 texts on Countdown page | Preset chips + custom row; delete explanatory copy. |
| U17 | Pet page | `PikuPetPage.kt:56` | Already minimal (Max/Mini selectors only — locked) | **Do not touch.** New StandBy pet slot must not add pet settings here. |
| U18 | Alert colours | `AlertColoursUi.kt:55` | Sheet per colour `:165` | Keep; preview = production card (locked pattern). |
| U19 | Safe mode | `MainActivity.kt:213` | Rare screen | Keep text — clarity beats minimalism in recovery. |
| U20 | Island cards/pill/HUDs | `IslandCards.kt` (353 texts), `IslandPill.kt`, HUDs `:7060`–`:10999` | Card text density is feature-driven | Locked card rule already: icons not text buttons, max function/min space. Audit per-card on phone, not by text count. |

Navigation note: 36 `Page` enum entries, 4 tabs
(`SettingsUi.kt:231,260`) is right-sized. New features add
**rows, not pages**: StandBy → Appearance row (+ Dream picker
intent), Calendar pill → Features row, Clean status bar →
Appearance row. No new tab, no new page.

---

## 4. Size savings without sacrificing feature/quality

| # | Saving | Est. | Risk |
|---|---|---:|---|
| S1 | Remove unused `material-icons-core` dep | small post-R8, removes risk | none (zero usages) |
| S2 | `resConfigs("en")` — strip library locales from `resources.arsc` (0.47 MB) | 0.2–0.4 MB | verify no locale the owner ships; app strings are English-only |
| S3 | Plus Jakarta: subset to used glyphs or single variable font (4 files, 516 KB raw) | ~0.15 MB | visual parity check; keep 4 weights' look |
| S4 | Piku frames: re-encode webp at display size/quality, atlas per story (469 zip entries → 16) | 0.9–1.4 MB (30–50% of 2.83 MB) | Roborazzi + phone verdict; frames are 680×168 for a ≤312dp pill — test 510×126 |
| S5 | Exclude transitive emoji2/appcompat if CameraX/material allow | 0.1–0.2 MB dex | glyph rendering test on ColorOS; revert if any emoji regresses |
| S6 | R8: `-repackageclasses`, aggressive `proguard-android-optimize` already on | marginal | test Shizuku AIDL + reflection paths |
| S7 | `android:extractNativeLibs` legacy packaging already compresses .so | done | — |

Realistic total without touching features: **~1.3–2.1 MB**
(20.4 → ~18.3–19.1 MB arm64). 

### 4.3 Owner-decision only (feature tradeoffs, NOT recommended silently)
- Devanagari OCR bundle includes Bengali models
  (`Beng_ctc` ≈ 0.30 MB in-APK). Dropping = Bengali OCR gone.
- Unbundled ML Kit (Play services download) would save ~8.9 MB
  but breaks offline-first + no-INTERNET promises. **No.**
- ZXing removal saves little dex and kills the QR fallback
  ladder. **No.**

---

## 5. New module: StandbyCalendarClean.kt

New files only:
- `app/src/main/java/com/mohnish/island/StandbyCalendarClean.kt`
- `app/src/test/java/com/mohnish/island/StandbyCalendarCleanTest.kt`
- this report.

### 5.1 StandBy charging clock
Pure `StandByLogic` (show/exit policy, minute-step pixel-shift
orbit ±6dp, locked battery bands, night/full dimming,
minute-aligned tick, time/date/battery/ETA text) +
`StandByClockContent` (OLED true black, portrait stack /
landscape bedside split, `nextEvent` + `footer` slots, static
band ring, no animation loop) + self-ticking `StandByClock`
(sticky battery read per minute tick, no receiver) +
`StandByDreamService` host (fullscreen, non-interactive,
`screenBright=false`) — **ready but not registered**.

Coordinator wiring (after owner approval):
1. Prefs: `standby_enabled=false` (default OFF), `standby_24h`,
   `standby_seconds=false`.
2. Manifest: DreamService entry (exported,
   `BIND_DREAM_SERVICE`, `android.service.dream` meta-data).
3. Appearance row → toggle + "Choose in system settings"
   (`Settings.ACTION_DREAM_SETTINGS`); preview = `StandByClock`
   in a dialog/fullscreen with `preview=true` input.
4. Optional: feed `CalendarStandBySlot` into `nextEvent` slot;
   pet/moments into `footer` (pet default OFF stays).

### 5.2 Calendar next-event pill
Pure `CalendarPillLogic`: events **passed in**, ongoing beats
upcoming, declined/cancelled/all-day/blank/past filtered,
mirrored-calendar dedupe, lead window 60min, horizon 24h,
`pillVisible` only ongoing/starting-soon (never squats the
pill hours early), `refreshDelayMs` boundary wakeup (no
polling), countdown/title/StandBy-line text.
`CalendarPillContent` fits the uniform 136×41dp shell contract;
`CalendarStandBySlot` is the StandBy line.

**⚠️ PERMISSION DECISION (owner/coordinator, before any wiring):**
`READ_CALENDAR` was removed before and is absent in v4.2.76
(only insert-intents in `SenseScanUi.kt:1218`,
`QrPayload.kt:1327`, `Toolbox.kt:16`). Options:
(a) re-add as opt-in runtime permission, default-OFF toggle,
requested only on enable — truthful next-event;
(b) no permission, calendar-reminder notifications via existing
listener — lossy, cannot promise next event;
(c) no permission, pinned countdowns only — already shipped.
Recommendation: **(a) opt-in only**. Nothing in the new module
requests/declares/assumes the permission;
`REQUIRED_PERMISSION_IF_APPROVED` exists so the decision is
explicit in review. If (a): query `CalendarContract.Instances`
(next 24h), map to `EventInput`, schedule `refreshDelayMs`
wakeup, re-query on unlock/listener-connect/toggle. Privacy:
titles never logged (DiagLog rule), never leave device.

### 5.3 Clean status bar
Pure `CleanStatusBarLogic` + `CleanStatusBar` adapter +
`CleanStatusBarStore` interface (coordinator backs with Prefs).
Default **OFF**. `Settings.Secure.icon_blacklist`, hideable
slots only (alarm/bluetooth/volume/zen/headset/location/sync/
tty/speakerphone/cast) — battery/clock/signal/wifi are
**never hideable** (island doesn't replace them). Merge
preserves existing user entries; snapshot-before-write;
exact restore (delete key if originally absent); merge-restore
keeps later user edits; readback verification = ColorOS guard
(mismatch → restore + `UNSUPPORTED_OEM` + stop, 3-attempt cap,
no OEM fight, never stuck); restore on toggle-off/master-off
and on boot/service anchors while disabled-but-applied.
Mechanism = existing one-time `WRITE_SECURE_SETTINGS` grant
(same as HeadsUpBlock; Shizuku grant-once, never runtime).
Escape hatch documented: `adb shell settings delete secure
icon_blacklist`. Known limit, state honestly in UI: if the app
is uninstalled while applied, the blacklist persists until
restored by adb — same family as banner block; default OFF +
master-off restore keep the window small. ColorOS may ignore
`icon_blacklist` on some builds (`oemMayIgnore` warns, readback
decides — never pre-block, some builds obey).

Coordinator wiring: Prefs keys (`clean_status_bar_enabled=false`,
slots, original present/value with **commit()** durability,
written, applied, attempts, readback), Appearance row with
`statusText`, slot picker (chips), reconcile calls on
toggle/master/service-create/boot (restore-side only when
disabled). Status via popup if action needed, row subtitle
otherwise — never toast.

---

## 6. Top fixes for the coordinator (apply order)

1. **B1** LiveMirror 1s → change-driven (battery, invisible).
2. **S1+S2** remove material-icons-core, `resConfigs("en")`
   (size, zero feature risk, verify arsc diff).
3. **U1** Notifications page declutter (most-seen clutter).
4. **B2** shared tick hub for clock/timer digits.
5. **S4** Piku frame re-encode/atlas with Roborazzi + phone
   verdict (biggest safe size win).
6. **U6** merge duplicate Library surfaces.
7. **B3** infinite-transition visibility audit.
8. StandBy/Calendar/Clean wiring **only after** owner decisions
   (§5.2 permission, §5.1/5.3 toggles) — module is ready,
   defaults are OFF, nothing self-activates.

## 7. Verification status

- New-module unit tests written (`StandbyCalendarCleanTest`,
  24 tests: policy, bands, shift bounds, calendar pick/filter/
  dedupe/refresh, blacklist merge/exact+merge restore, decide
  never-stuck paths, OEM guard). Compile/test run result is in
  the handoff report — a concurrent build held the Gradle lock
  during this audit, so treat the coordinator's build as the
  compile gate if the run could not complete here.
- APK numbers measured from the existing release APK; no
  rebuild was performed for this audit.
- Phone verdict remains the gate for StandBy feel, Clean
  status bar on ColorOS (readback), and any frame re-encode.
