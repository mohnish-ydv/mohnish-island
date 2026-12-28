# QA — Mohnish Island v4.2.80 (vc507, local only)

Owner orders 2026-12-28 08:20 + 08:22 IST. Nothing uploaded to
GitHub. No INTERNET permission. Phone verdict is the gate —
headless renders/tests below are not phone proof.

## Decide declutter

Result state in every mode is now: the stage (wheel / orb / coin
/ dice / number), ONE integrated result banner, ONE primary
action (Again / Roll / Pick), and one quiet "•••" More button.
Everything else moved into a single in-HUD More sheet per mode —
nothing deleted:

- Wheel result: winner banner + Again + •••. More sheet: Edit
  names, Shuffle, name chips (tap = edit), Restore removed,
  Remove-winner toggle + "Remove <winner>", spin speed
  Slow/Normal/Fast, Recent + Clear. The old stacked control row
  (which clipped off the right edge on the phone), name-chip row,
  Recent row and "Wheel · Harsh" footer are gone from the main
  screen.
- Yes/No: one banner carries result + score ("YES wins 1–0",
  mid-series "YES · 1–0") + Again + •••. More: Best of
  1/3/5 + Reset + series line, Include Maybe, Recent + Clear.
  The old triple duplication (winner pill + score pill + footer)
  is gone.
- Coin: same pattern ("Heads wins 1–0"). More: series, Recent.
- Dice: faces shrink to fit (no clipped scroll row), Total
  banner, Roll + •••. More: dice count, d6/d10/d20, Recent.
- Number: display + range fields + Pick + •••. More: range
  presets, No repeat, Recent.
- History footer removed in all modes; history still recorded
  and shown only inside More.

## Teams — own members, separate data

- Teams now has its own members: add / edit / remove (chip ×,
  tap name = edit, "+ Add", Edit), team-count stepper, Make
  teams, Reshuffle, clean team cards / order list. Empty state
  is a dashed "+ Add members" card filling the stage (the old
  empty green void is gone). Validation is a popup with ×
  (members < 2, or teams > members), never a toast.
- Data separation proof: wheel names live in prefs key
  `decide_names`; team members live in a different key
  `decide_team_members` (default blank, no default names).
  `DecideHud()` wires them through separate state/callbacks, so
  editing one can never change the other. Covered by unit test
  `teamsMembersStoreIndependentOfWheel`.
- Member editing reuses the overlay name editor with synchronous
  focusable flip + keyboard focus retry (same fix as wheel).

## Gully Cricket fixes

- The blank yellow pill was the centre "Share scorecard" hero
  button (duplicate of bottom Share, label clipped invisible).
  Removed; match-won card is trophy + result + summary only.
- Duplicated win text removed: context strip now says "Match
  complete", the result text appears once in the centre card.
- Clipped button text fixed: hero/extra/ghost button labels got
  explicit lineHeight + padding (IslandFont metrics). "Start
  Team B innings" renders fully (screenshot verified).
- Bottom Undo / Share / New match unchanged.

## Gully editable lane rules (gear in scoreboard header)

Research basis: gully/street cricket has no rulebook — each lane
agrees overs, wide/no-ball values, team size, last-man batting
before play (gully-cricket.com, boxcy.in, cricjosh.in,
nukkadtonation.com). One-tip-one-hand / six-and-out / no-LBW are
umpiring calls the scorer already records as Wicket, so they are
not engine settings. Editable, persisted (`gully_rules`),
defaults = old behaviour:

| Setting | Default | Range |
|---|---|---|
| Team names | Team A / Team B | text, 24 chars |
| Overs | 6 | 1–20 |
| Balls per over | 6 | 3–10 |
| Players per team | 11 (10 wickets) | 2–11 |
| Wide runs | 1 | 0–3 |
| Wide counts as ball | off | toggle |
| No-ball runs | 1 | 0–3 |
| No-ball counts as ball | off | toggle |
| Last man standing | off | toggle |

Behaviour: team names apply instantly (labels only). Scoring
rules apply to a fresh match immediately; mid-match they are
saved as defaults and the sheet says "Rules apply to next
match" — a live match is never corrupted. New match uses the
saved lane rules. Undo is correct under custom rules (each ball
records whether it counted as a legal ball at record time).

Engine proof (unit tests): defaults match old behaviour; 4-ball
over ends over + innings (+ undo); wide = 2 counts as ball and
no-ball penalty 0 honoured (+ undo); players/last-man wicket
limits; live match untouched by rule change; result text not
duplicated in strip.

## Tests

- DecisionHelperTest 29/29, ToolboxExtrasTest 20/20,
  V480ScreenshotTest 12/12.
- Full suite: 1495 tests, 11 pre-existing failures unrelated to
  this change (LiquidGlass/backdrop class-file version under
  JDK 17 in Robolectric, LaunchTest, SettingsToggleSnapbackTest,
  ToolboxSettingsLogicTest category expectation), 1 skipped.

## Screenshots rendered and viewed

app/src/test/screenshots/com.mohnish.island.screenshots.
V480ScreenshotTest.*.png — wheel result, wheel More sheet,
Yes/No result, Coin result, Dice result, Number result, Teams
members, Teams result, Gully live, innings complete, match won,
rules sheet. Fixes made from viewing: mode-pill label overlap,
Coin More button squeezed by banner, Gully team-name truncation,
rules Done button width, More-sheet bottom clipping.

## Known limits / phone-test steps

- Overlay keyboard for Teams member editing and Gully team-name
  fields must be verified on the phone (focus + typing + Done).
- More sheets scroll if content exceeds HUD height; check feel.
- Gully: change overs/balls/wide value, start new match, score
  an over; mid-match rule change must show the next-match note.
- Decide: spin → winner row only; ••• opens options; Teams add
  members, make teams, reshuffle; wheel names unchanged after
  editing team members and vice versa.

## APKs (signed, existing Island key, cert SHA-256
b10a522c…def1 — same as v4.2.79; package com.mohnish.island,
versionName 4.2.80, versionCode 507, minSdk 28, targetSdk 35,
no INTERNET permission in either APK)

- Mohnish-Island-v4.2.80-arm64.apk — 20,536,570 bytes —
  SHA-256 cb3b3e9a9a893dde03ce5f9a189031733302ddbbff911432a1003faa67d1a8c4
- Mohnish-Island-v4.2.80-universal.apk — 25,911,321 bytes —
  SHA-256 2324571fa54a1f81a335ad4cece657177e35608aac2b91f1c6569643487ee8e9

Both in ~/workspace/goals/mohnish-island-custom-dynamic-island-app/files/.
