# QA v4.2.77 (vc504) — local only, NO GitHub
Base: merge tree v4.2.76. No INTERNET permission (aapt verified both APKs).
- arm64 20,264,438 B sha256 b0b69c07429f1b2bf9433a3f6e24de54298c244273a03ae3294ef0fb5851129b (v76: 20,404,049 — smaller despite features)
- universal 25,639,189 B sha256 bd111356eebca540dcfe24b8d166a34d3bd88c700ae4334eeb51c0ec45fd4ba1 (v76: 25,778,800)
- apksigner v2 verifies both, same release key, min28/target35.

## Shipped
1 India stage parser+transit/ride (stage card, plate/platform/delay, terminal expiry, OTP/payment abstain)
2 Try-a-notification + Why-didn't-show (Repair, real gates)
3 Privacy Pause default ON, no toggle
5 Gully Cricket Toolbox tile (add via Play group; owner layout untouched)
6 Media redesign card+pill, spinning vinyl, art tint, last-8, real session custom action only (no fake Save)
7 Network speed pill opt-in OFF
8 Battery Saver toggle + optimisation (icons-core removed, resConfigs en, size down; vinyl decorative gate)
9 Decide tile: wheel/Yes-No/coin/dice/number/teams. Samjho/Island Lab REMOVED per owner. OTP Carry-Back NOT built. Notification history REMOVED per owner.
10 Download parser broadening, StandBy dream (4 faces, default OFF, component-gated), Calendar pill opt-in OFF+grant, Clean status bar OFF+exact restore+anchors
+ Completion sounds timer/pomodoro/countdown (silent/DND respected, toggle ON)
+ Draw fountain icon fix (was blank) + never-blank fallback
+ Pet collapsed pills notch-safe wings (charging bolt/% fixed; shell arc top segment + right marks integration noted)

## Tests
Targeted debug: IndiaStage/MediaRedesign/DecisionHelper/CompletionSounds/StandbyCalendarClean/PrivacyNetworkBattery/ToolboxExtras/BalLaunch/V446/PetPlacement — 186 run, final rerun of 2 fixed classes pass.
Full release unit: 1424 tests, 77 fail = 72 Roborazzi screenshot + 2 Robolectric activity-resolve + 1 Java21 backdrop class (release-variant infra) + 2 source-scan (fixed, rerun pass). Goldens NOT re-verified this build — phone verdict gates look/feel.
## Phone gate
India card real Zomato/Uber, media vinyl/custom action Spotify, StandBy picker+faces, calendar grant, clean bar ColorOS readback, privacy pause earbuds, sounds loudness, Decide wheel, cricket, pet charging pill notch, draw fountain icon.
