# QA v4.2.81 (vc508) — local only, NO GitHub

Date: 2026-12-28. Base: v4.2.80 (vc507) in mohnish-island-merge.
Phone verdict is the gate; headless renders are not phone proof.

## 1. Gully blank hero button — root cause + fix

Root cause (measured, reproduced): Plus Jakarta metrics are normal
(unitsPerEm 1000, ascent 1038, descent -222, natural line 1.26em).
The blank was a **squeeze**: the hero is the last child of a weight
column; at the real HUD height (CRICKET_DP 528 - back row ~48 =
~480dp, less on short screens) and fontScale > 1, column content
exceeds the play area and the button box is coerced below
padding+label; the clip cuts glyphs to a blank coloured pill.
v80's screenshot harness rendered at 580dp with no back row, so it
never saw it. Reproduced in V481 golden at 480dp/fontScale 1.3:
green pill blank, match-won Share blank, New match ghost missing.

Fix (no feature removed; match-won labelled actions restored):
- `islandButtonTextStyle()` (IslandTheme): IslandFont, lineHeight
  1.35x, includeFontPadding=false, LineHeightStyle Center/Trim.None.
  Applied to Gully hero/extra/ghost/step/stepper/confirm and Decide
  primary/chips/mode pills/More/step/result banner.
- Hero: heightIn floor, width-fitted label size (always ONE line —
  a wrapped second line was the match-won blank), semantics label.
- Innings-complete + match-won: BoxWithConstraints adaptive tiers
  (numeral/trophy/result/summary/spacers shrink on short HUDs).
  Match-won: Share scorecard gold hero + New match ghost, side by
  side when compact. Nothing removed to fix clipping.

Eye-inspected goldens (480dp, fontScale 1.3): "Start Team B
innings" visible, "Share scorecard" + "New match" visible, footer
and Wicket/Wide/No-ball labels unclipped, Decide mode pills readable.

## 2. Idle pet pill right cut — root cause + fix

Root cause (measured via fontTools on plus_jakarta_semibold.ttf):
width model used 0.66em for `%`; real advance is **1.022em**
(digits 0.600em, colon 0.347em). "54%" was under-measured ~5dp at
14sp, glyphs overflowed the zone into the shell clip. Edge pad 6dp.

Fix: textWidthDp digit 0.62 / colon 0.38 / % 1.06 / +3dp safety;
MIN_PAD 6 -> 8dp; wings fit check + right-edge clamp; shrink-to-fit
keeps both pads; cluster combo preference (readable type + pet >=
28dp first); charging settle text box 38 -> 44dp with font steps
(100% real widths 42/37/31dp at 15/13/11sp).
Tradeoff, stated honestly: stacked wings type steps to ~13sp in a
52dp wing and wide-notch to 10sp — never clipped beats nominal size.
IdlePillDesignTest expectations updated to the honest geometry.

Eye-inspected: wings/cluster/no-pet 9:36 + 54% and charging 100%
fully inside, clear right pad, pet ring intact.

## 3. StandBy — 4 templates + custom photo + own page

Old faces (Aurora/Halo/Stack/Editorial) removed; stored old style
migrates to Mist GT. New faces, original artwork plates cleaned of
baked clock/date/battery (live native clock/date/battery pill over
plate, not baked text): **Mist GT** (supercar fog), **RISE**
(crimson hero), **Discipline** (samurai, live analog dial),
**Eclipse** (astronaut). Plates WebP 720px q72 in drawable-nodpi,
~221KB total. Night dim veil, brightness rail, schedule, pixel
shift, swipe pager preserved.

Custom face "My photo": upload via photo picker; automated crop
(<=1440px, EXIF rotation), automated time placement (darkest zone)
and dim (from luminance); minimal edit on the StandBy page:
drag-pan/pinch-zoom crop, time position (Top/Centre/Bottom), time
style (Thin/Bold/Serif/Analog), dim slider, change/reset/remove.
Photo stored filesDir/standby/custom.webp; backup export/import
includes standby/ dir + custom settings keys (allowlisted).

StandBy own dedicated minimalist page (Page.STANDBY): master
switch + setup, live swipeable preview (real StandByClock), face
picker (4 templates + My photo), custom edit section, brightness
day/night sliders, schedule + 24h + auto-open-while-charging.
Features shows one link row only — no giant card.

Eye-inspected goldens: all 4 templates + custom (BOTTOM/BOLD/dim)
match 2026-12-27 preview composition; live 09:41 / SUNDAY · 27
DECEMBER / 82% CHARGING pill; dots no longer overlap battery pill.

## Tests

Debug unit+screenshot subset BUILD SUCCESSFUL: V481Test (8 new),
V481ScreenshotTest (13 goldens, eye-inspected), V480ScreenshotTest,
ToolboxExtrasTest, DecisionHelperTest, IdlePillDesignTest,
StandbyCalendarCleanTest, StandByScheduleTest.
Full suite not re-run; v80 baseline had 11 pre-existing failures
(LiquidGlass/backdrop Robolectric JDK17 class-file, LaunchTest,
SettingsToggleSnapbackTest, ToolboxSettingsLogicTest).

## APKs (signed same key, cert SHA-256 b10a522c...def1, no INTERNET)

- Mohnish-Island-v4.2.81-arm64.apk — 21,038,578 B
  sha256 351eba2cd8379008446f3725e382620eb9adb26294f4457cd33534dac124cc0c
- Mohnish-Island-v4.2.81-universal.apk — 26,413,329 B
  sha256 84b5f5a13b0f2683b6e23b749163878ce69c77472a6efcd134273fb6763a8f2e
- package com.mohnish.island, versionCode 508, versionName 4.2.81,
  minSdk 28, targetSdk 35. INTERNET permission count = 0 (aapt2).
- Copied to goals/.../files/. NOT uploaded to GitHub.

## Phone-test checklist (unproven headless)

1. Gully innings-complete + match-won at owner's font scale:
   labels visible, Share/New match tappable.
2. Idle pet pill on K12x punch-hole: 9:36/54% clear of right edge.
3. StandBy page: swipe preview, pick each template, Open now,
   dream/screensaver host, brightness rail, schedule.
4. Custom photo: upload, auto placement/dim sanity, drag/pinch
   crop, position/style/dim edits, remove; backup export/import
   round-trip keeps photo + settings.
5. Charging pet collapsed 100% not clipped.
