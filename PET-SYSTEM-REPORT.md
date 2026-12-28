# Piku Pet System — Owner Flow Report (vc483)

Branch `feature/piku-pet-system` in `~/workspace/mohnish-island-pet`
(isolated copy of production v4.2.64 vc476; production tree and
GitHub untouched, nothing published).

## Owner flow implemented (2026-12-26, vc482 rejected)
vc482 put the pet stage inside the expanded charging card
(wave top, pet below, huge empty). That placement is gone.
Exact flow now:
1. Plug in (live charging arrival, pet ON) -> Piku story
   strip plays for the animation's own duration
   (280ms shell morph-in + 96 frames @1.25x = 3,448ms).
   Balanced full strip at expanded width, height follows
   the 680x168 panorama ratio (344dp wide -> 85dp strip,
   Piku ~75dp tall, cable left / chip centre / phone
   right, no empty band, no crop).
2. Story ends -> shell shrinks to the uniform collapsed
   136x41 charging pill with a DIFFERENT Piku face/action
   (celebration frame head crop + bolt badge; percent and
   perimeter arc untouched).
3. Tap pill -> ORIGINAL expanded wave battery card,
   pet-free. `IslandCards.kt`, `Models.kt` and the wave
   file `IslandWidgets.kt` (LiquidBackground) are
   byte-identical to baseline d73e3da (git diff = 0 lines).
   Idle expanded card is likewise original again.

Generalised structurally: `PikuPetLogic` is the registry
(live type / quick event -> story asset) and IslandState
owns one story clock. Only alerts with a real relevant
action asset play: charging (live) and USB-connected
(quick, same plug-in choreography) -> story -> gone, no
pill left. Other alerts keep exact current behaviour
until their own asset lands; adding one is a registry
entry + frames, flow unchanged. OTP / payment / call
NEVER get a pet and preempt a playing story (live or
quick capsule) instantly in the same state pass; capsule,
expand, sheet, reply, swap, unplug, dismiss, gate-hidden
and master/pet-off also stop it synchronously. Updates
(percent/watt ticks) never replay the story. Tap during
the story morphs the strip straight into the expanded
original card.

Pet OFF (`Prefs.pikuPetEnabled`, default OFF): every new
path gated off, behaviour identical to production. Old
rejected pet stays hard-off. Reduced motion: static
settle frame. Runtime unchanged: off-main decode,
4-frame pinned LRU, epoch interrupt, no
recycle-while-drawn, spring C 0.86/300.

## Measurements (actual, JDK 21)
- `:app:testDebugUnitTest :app:assembleDebug`:
  1,137 tests, 0 failures, 0 errors, 1 skipped.
  PikuPetTest covers registry/preempt/start contract,
  strip geometry, collapsed-face crop bounds, LRU.
- Pixel proof: new golden
  `piku_expandedCharging_petOn_matchesBaseline.png`
  (pet ON, same data/clock as baseline `card_charging`)
  is MD5-identical to the baseline golden
  (6e09f67c184cd27eebb7409c6ee46841, 0 differing pixels);
  `verifyRoborazziDebug` filtered piku_* + card_charging
  passes. Collapsed-face and story-fill screenshot tests
  assert real Piku-green pixels (blank-face regression
  was caught and fixed this round).
- Debug APK vc483 / 4.2.64-piku-pet,
  `com.mohnish.island.pettest`, label "Piku Pet Test",
  single launchable activity (MainActivity, aapt2),
  NO INTERNET permission (aapt2 dump permissions),
  stable pettest signer CN=Piku PetTest Debug
  (cert SHA-256 14d824e8...f8f, apksigner verify).
  45,038,083 bytes, SHA-256
  7d1cdeab466cd1095359be2a505aa323d8429cf64944fef43ca4288f3db4501e
- Delivered (overwritten):
  goals/mohnish-island-custom-dynamic-island-app/files/Piku-PetSystem-DEBUG.apk

## Honest remaining / unverified
- Phone verdict pending (the gate): plug-in story ->
  shrink to face pill -> tap = untouched wave card;
  unplug/OTP/call mid-story instant stop; repeat
  plug/unplug; USB quick story -> gone; pet-off exact
  old island. Headless tests cannot prove feel/hang.
- Only charging + USB have a real action asset; other
  live/quick alerts intentionally get no story yet
  (wrong-action animation is worse than none).
- Story does not start if the island is expanded, a
  sheet/reply/capsule owns the surface, or charging
  does not own the collapsed pill (fresh-notification
  guard): the face pill still appears after.
- ChatGPT board variant noted, NOT implemented (scope
  unchanged per owner order): compact-pill connector
  intro 2.05s vs story 3.2s. No toggle/preview hook
  added — it would be dead UI until Mohnish picks it;
  the registry/clock can host it later as a second
  story spec.
- Test steps: install over vc482 (same signer), Pet
  page -> Living Island Pet ON -> Test charging
  animation (story -> pill -> tap card), then real
  plug-in, unplug mid-story, OTP/call mid-story.

## Registry + gallery scaffolding (vc484, 2026-12-26)
Variant A integration prep, no new assets, vc483 flow
unchanged. `PetStoryRegistry.kt`: all 53 alerts (22 live
CardTypes + call + 30 quick CapsuleEvents) with alertId,
kind, status (READY charging+usb_mounted only; PLANNED
slots; NEVER_PREEMPT otp/payment/call; NEVER_SURFACE
myqr/scanner/toolbox/idle/volume/brightness/flashlight/
widget), priority (1000/500/100), exit, source
(Frames/Procedural), collapsed face, state gate.
Eligibility/clock/surface/face now registry-driven with
charging defaults identical (3448ms). Private/sensitive
cards never start and cancel a playing story. Pet page
gallery: Live/Quick/No-pet sections, Test only on READY
rows via production paths (Previews.show /
CapsuleHub.firePreview), PLANNED rows show exact asset
folder. Asset contract in PET-STORY-REGISTRY.md.
QA locked in PetStoryRegistryTest (10 tests): wave proof
(golden MD5 identical 6e09f67c..., IslandCards/
IslandWidgets/Models diff vs d73e3da = 0 lines), no-pet
transitions, updates/repeats coalesce no-restart,
state-truthful gates. Full suite JDK21: 1147 tests,
1 failure (story contentDescription renamed by the
refactor) fixed; filtered piku_*/registry/PikuPet +
assembleDebug pass after fix. Debug vc484.

## Final integration vc485 (2026-12-26)

All truthful alerts integrated. Registry: 70 entries,
58 READY (28 live variants + 30/30 quick), 1 PLANNED
(clock_alarm — no ringing producer, clip not shipped),
11 NEVER (otp/payment/call preempt; flashlight/volume/
brightness/widget/toolbox/scanner/idle/myqr surface).
Procedural poster renderer implemented (poster + spring
C micro-motion, confirmed-state arcs/dome, off-state
desaturation). State gates, split segments, nav mirror,
download percent-scrub, coalescing and no-pet
transitions enforced in PetStoryRegistry.specForCard +
IslandState; see PET-STORY-REGISTRY.md.

- Pack: 4,615,518 B WebP, 804 files, 32 asset folders
  (in-APK piku entries 4,622,556 B uncompressed).
  Excluded: alarm 307,480 B, torch 242,814 B,
  low_battery_plug 83,164 B, volume+brightness posters
  11,600 B.
- Tests JDK21: 1,150 tests, 0 failed, 1 skipped
  (full :app:testDebugUnitTest, clean rerun).
- Wave proof: git diff d73e3da IslandCards/
  IslandWidgets/Models = 0 lines; expanded charging
  golden MD5 6e09f67c184cd27eebb7409c6ee46841 =
  card_charging baseline golden.
- APK vc485 (4.2.64-piku-pet, com.mohnish.island.
  pettest): 49,173,212 B, SHA-256
  ca415d66e54392b8d05d32fc5b1351b9c6ca5b9f1b9d60547869
  3f76f9b33b80; signer SHA-256 14d824e8...295f8f
  (stable pettest key); aapt2 permissions: no INTERNET.
- Design board: Piku-PetSystem-DesignBoard-vc485.png
  (2100x4478, settle/poster pose + face inset per READY
  alert).
- Remaining: phone verdict (feel, readability, alpha
  banding, 340x84 quick softness, badge placement,
  timing, real producer states); alarm awaits ringing
  producer; nav straight/roundabout/unknown/rerouting/
  arrived intentionally no-pet; stage-transition stories
  fire on arrival in that state (live updates never
  restart); bluetooth pucks stay apart (arcs+label carry
  connected state); USB gate is attach broadcast; voice
  clip plays once, no fake amplitude loop.

## Placement selector vc486 (2026-12-26)

Pet page Placement selector, 3 switchable variants,
default Story A (vc485 behaviour exact). Final
measurements per ChatGPT verdict (supersedes the
188x44 centreline / pocket-zone draft):

- COLLAPSED (Proposal 1, wins): shell never leaves
  136x41. Zones 6 pad + 30x32 stage (x6..36, Piku
  visible 28.2dp, focal-pan crop tracking his body)
  + 5 gap + 24 album (x41..65, artwork/icon else
  identity glyph disc) + 5 gap + 60 text (x70..130)
  + 6 pad = 136. Arrival is a micro-action only:
  450..850ms (tail 25 frames x33ms=825ms; state clock
  clamped 450..850 for every READY alert), then
  settle. Charging settle keeps zones (face 28 in
  stage, album bolt disc, % text, arc untouched);
  other live settle identity + stage-corner badge;
  quick micro -> gone. Tap = original expanded card.
- NOTCH_STRIP (Proposal 2, conditional hybrid): thin
  top-flush strip, height 28 r14, width 112..132 from
  runtime cutout insets (92 + cutoutW + 16; 24dp
  cutout -> 132). Stage/text zones keep 8dp clearance
  from the cutout rect (dead = cutoutW+16 centred;
  132/24: dead x46..86, stage x6..40, text x90..126,
  value/state text only). Arrival only, shrink to
  136 settle (quick gone). CONDITIONAL: screen/voice
  recording hosts fall back to Collapsed micro —
  never duplicates system recording/privacy chip
  (no privacy-chip detector exists in-app; host-type
  fallback is the guard).
- STORY_A: unchanged full strip (344x85 at 360dp
  screen, top = max(status,cutout)+8, label chip).
- Idle merge: pikuPetEnabled alone drives idle
  presence (old petEnabled hard-off everywhere,
  expanded included). Idle settle album+pet in
  Proposal-1 zones (face stage, album bolt/battery
  disc, battery text). Idle pill arms on pet-on even
  if idle pill toggle off; time yields to pet.
- All 58 READY alerts use the placement pattern
  (registry-driven, no per-alert geometry code);
  OTP/payment/call NEVER + preempt in every mode;
  placement frozen at story start.
- Wave proof: git diff d73e3da IslandCards/
  IslandWidgets/Models = 0 lines; expanded charging
  golden MD5 6e09f67c184cd27eebb7409c6ee46841 =
  card_charging baseline; verifyRoborazziDebug
  piku_* + card_charging passes. New screenshot
  tests render collapsed/notch/idle/settle zones
  with real Piku-green pixels.
- Tests JDK21: 1,162 tests, 0 failed, 1 skipped
  (full :app:testDebugUnitTest + assembleDebug).
- Pack unchanged: 4,622,556 B piku assets in APK
  (836 entries), no new assets. APK vc486
  4.2.64-piku-pet com.mohnish.island.pettest:
  49,235,992 B, SHA-256
  0070c502d9912805ccccd868ea7d80f46dd117a6cbe22188cd9
  bbbda90612610; signer SHA-256 14d824e8...295f8f
  (stable pettest key); aapt2: no INTERNET,
  single launchable MainActivity.
- Remaining: phone verdict per mode (micro-action
  readability at 28dp visible, album/text congestion,
  notch strip vs real cutout/privacy chip, focal-pan
  smoothness, settle crossfades). Headless renders
  inspected: collapsed/notch/idle/settle zones read
  clean; face crop left edge tight (vc483 crop kept).
