# QA v4.2.78 (vc505) — local only, NO GitHub

## APKs
- arm64: `Mohnish-Island-v4.2.78-arm64.apk` — 20,404,786 bytes
  SHA-256 `283298dd8043218d215eeddc2fff5168376c71c36192b3debbe00a8ba866c0ed`
- universal: `Mohnish-Island-v4.2.78-universal.apk` — 25,779,537 bytes
  SHA-256 `e76fe70036ef342f7d3446532d3927b6ad8ca4ccc3a8e48b3aa60aaea549ca78`
- Both in `~/workspace/goals/mohnish-island-custom-dynamic-island-app/files/`
- apksigner verify: same signer both,
  cert SHA-256 `b10a522cdef0713317e3083da2c585914ce9428aa101cd2abad4c4913fa8def1`
- aapt: versionCode 505, versionName 4.2.78, **no INTERNET permission**
- Dream preview resource packaged:
  `drawable/dream_standby_preview` + `xml/dream_standby`
  (previewImage), service label "Mohnish Island StandBy"

## Shipped
- **Gully Cricket**: stadium-night glass, deep green-black
  surface, zero Material buttons, content-sized 528dp HUD
  no scroll/void, glass scoreboard (live dot, innings chip,
  56sp tabular score, overs/RR, projected/chase context,
  spring progress, partnership + colour-coded this-over
  dots), 3x2 glass run pad (4 lime/6 gold, press spring,
  long-press 4=5), extras pills + long-press stepper,
  Undo/Share/New match ghost pills, new-match confirm
  popup, innings/match-complete hero CTAs, 4/6/W
  celebrations (input never blocked), event haptics,
  pure-black collapse. Pure logic + tests:
  thisOverEvents/partnership/projected/context/progress.
- **Decide**: jewel radial-gradient segments, fixed gloss
  dome, metallic rim + pegs, flapper pointer (-18° snap,
  segment-colour dot), SPIN glass dome, ambient stage
  glow, winner dim/glow-arc/confetti/banner Again/Remove,
  duplicate header/inner card removed, colour-chip legend,
  edit-only textarea, sliding mode pill, Yes/No delayed
  reveal, coin/dice/number/teams stage polish, feather
  tick haptics + quiet tick/win sounds, drag/flick wheel
  (winner drawn first). **Blank names by default**,
  SPIN disabled <2, empty invite. Edit-button root cause
  fixed: names + number fields wired to
  `rememberHudTextFocus` (overlay window focusable +
  keyboard retry); raw BasicTextField never opened it.
- **Timer/Pomodoro/countdown alarm**: repeating alarm on
  USAGE_ALARM stream until Stop/Snooze (ColorOS Clock
  pattern), gain escalation 0.55→0.80→1.35, 5-min cap,
  5-min snooze, vibration cycles, yields to calls, never
  raises stream volume or disables DND. Stop/Snooze on
  timer + Pomodoro cards; pill tap stops.
- **Toolbox default-added**: Gully + Decide in DEFAULT;
  existing layouts migrated once via seen-stamp
  (`toolbox_new_tiles_seen`), removals stick, no dupes,
  empty layout stays empty. Tests added.
- **India stage card**: stage track discs/glyphs, current
  glow, stageLabel caption, white plate pill,
  platform/delay/next-stop chips, ETA glass capsule,
  terminal check. Try-a-notification now renders the
  actual production card for parsed stage samples.
- **Network speed**: 12.5sp tabular wings (↓ left sky,
  ↑ right lime) on idle pill while traffic flows (pet
  idle keeps wings; expanded idle shows full pair).
  8.5sp notch microtext removed.
- **Calendar expanded**: sky #5AC8FA, date badge,
  title/time, lead/elapsed progress, countdown pill.
- **Battery Saver**: pill vinyl spin/EQ/glow gated,
  shape kept; expanded EQ gated too.
- **StandBy rebuild**: 4 geometrically distinct faces
  (Aurora gradient hero, Halo analog dial + battery arc,
  Stack HH/MM + vertical battery bar, Editorial serif +
  mini month calendar + segmented battery), living mesh
  gradient (#04060A, 3 blobs, minute-phase breathing, no
  idle loop), time-of-day palettes, red monochrome
  23–06, widget dock never empty (Date/Battery/Next
  fallbacks), gradient digits + minute roll,
  HorizontalPager finger-following parallax spring
  0.86/300, face + 24h persisted, chrome fades to 0
  after 2.6s, pixel shift ±4dp, night brightness 0.02,
  interactive dream (swipe), production preview in
  Settings, branded 960x540 dream preview thumbnail.
- **StandBy activation fix (ship blocker)**: root cause =
  system screensaver must be enabled + start-while-
  charging + our component selected; in-app toggle only
  enabled the component. Now: real state detected from
  Settings.Secure screensaver_* keys, honest checklist
  in Settings, one-tap system screensaver settings,
  "Open StandBy now", and a fallback `StandByActivity`
  over the lock screen that auto-opens on
  screen-off-while-charging / plug-in-while-locked when
  the dream is not fully configured (stands down once
  configured; toggleable, default on). Unit-tested
  selection parsing + fallback decision.
- **Minimalist audit**: toggles removed, always ON —
  download %/MB/time-left, swipe between alerts,
  completion sound, Share to Island (component kept
  enabled; stored prefs forced on in getters). Living
  Island Pet entry removed from Features/Island section
  (Home door + own Pet page only). No duplicate
  SettingsRow/HomeNavRow labels found.

## Verification
- `:app:compileDebugKotlin` — pass
- Targeted unit tests pass: V478Test (new),
  ToolboxExtrasTest, DecisionHelperTest,
  CompletionSoundsTest (updated for Decide sounds),
  IndiaStageTest — 114 tests in the targeted run
- Roborazzi record + verify pass: V478ScreenshotTest
  (gully_live, decide_blank, decide_names, india_stage,
  calendar_expanded, standby_aurora/halo/stack/editorial)
- All 9 goldens + dream preview PNG inspected visually;
  fixed: Gully hold·5 clipping, Decide legend clipping
  (wheel 212dp, HUD 580dp, legend 80dp), StandBy date
  truncation + chrome overlap + hero distribution

## Honest failures / phone gates (NOT verified here)
- StandBy dream + fallback activation on ColorOS:
  checklist detection, fallback auto-open over lock,
  dream picker thumbnail — phone verdict required.
- Decide edit keyboard opening in overlay, drag/flick
  feel, tick sound/haptic levels — phone.
- Timer alarm loudness/escalation/snooze on device,
  silent/DND behaviour with real alarm-stream volume.
- Gully celebrations/haptics/stepper feel; Decide
  winner moment; StandBy swipe/parallax/night dim.
- Network wings vs time/battery yield on real traffic.
- Full screenshot suite not re-recorded; only V478
  goldens verified. Existing goldens may drift where
  Features rows were removed (minimalist audit) —
  re-record before any release claim.
- Pet charging collapsed pill + battery wave/watt
  untouched by this change set (no code paths edited).
