# Pet Story Registry — final integration vc485

Branch `feature/piku-pet-system`. Variant A flow for every
truthful alert: live story strip -> collapsed 136x41 pill
(identity glyph kept + different Piku face badge; charging
face+bolt+%) -> tap = exact original expanded card (wave
untouched). Quick story -> gone. Pet default OFF =
production behaviour. OTP/payment/call/private/MyQR/
scanner never get a pet and preempt instantly.

## Catalogue (70 entries: 40 live incl. call, 30 quick)

- READY live (28 variants): charging (landscape flat
  USB-C swap, 96f), media / media_paused, gravl_message /
  gravl_notification / gravl_rest, navigation /
  navigation_left (mirrored), clock_timer /
  clock_timer_finish / clock_stopwatch (poster) /
  clock_pomodoro / clock_pomodoro_break (poster),
  screen_recording / screen_recording_paused,
  sports_score / sports_finished, voice_recorder /
  voice_recorder_paused, progress_indication (percent
  scrub) / progress_complete, app_uninstalled,
  live_update_delivery / _arriving / _done,
  live_update_ride / _ride_arrived, countdown (poster).
- READY quick (30/30): low_battery_20/10/5 (Live-A clip,
  plug falls short), device_unlocked, app_updated,
  wifi/headphones/airplane/vpn/usb on+off (reverse),
  bluetooth/hotspot/dnd/adaptive/dark/auto-rotate/sound
  x3 (poster + procedural spring micro-motion; arcs/dome
  only in confirmed state, off = desaturated, no overlay).
- PLANNED (1): clock_alarm — shake clip exists in the
  asset pack but no ringing-alarm producer exists in the
  catalogue (clock kinds are timer/stopwatch), so it is
  not shipped until a real ringing state exists.
- NEVER_PREEMPT: otp, payment, call (+ private/redacted
  content on any alert). NEVER_SURFACE: flashlight,
  volume, brightness (instant controls; torch/volume/
  brightness assets not shipped), widget, toolbox,
  scanner, idle, myqr.

## State gates (enforced in PetStoryRegistry.specForCard)

- Nav: GUIDING + right-family maneuver = right clip,
  left-family = mirrored clip; straight/roundabout/
  U-turn/merge/destination/unknown/rerouting/arrived =
  no pet (arrow never wrong; real UI arrow kept in pill).
- Download: percent 0..99 = crate scrubbed by real %
  (segment 0..28, never ahead, no lid pop); >=100 =
  landing segment; failed/indeterminate = no pet.
- Split segments: timer wind 0..27 / finish sparkle
  24..35 only at timerState=zero; screen-record red disc
  only while recording (paused = 0..11); media disc only
  while playing (paused = haul 0..14); sports celebrate
  only FT (live = dribble 0..13); voice rings only while
  recording (paused = 0..5, saved = none); delivery/ride
  segment = real stage; pomodoro focus vs break by phase;
  paused timer/stopwatch/pomodoro = no pet.
- Success only after broadcast: package removed/replaced,
  USER_PRESENT, profile/A2DP STATE_CONNECTED (bluetooth
  arcs only then, never pairing), AP/VPN/DND/wifi
  confirmed by producers, USB attach (LED stays grey).
- Private: generic-notification producer stamps
  extra["private"] for redacted/secret/private visibility;
  story label is registry-safe text, never title/body.
- Repeats coalesce: live updates never restart (isNew
  only, variant frozen in state at story start); same
  quick event repeat during its story is dropped, clip
  clock untouched. Quick preempts live; never alerts cut
  any story synchronously with no pet in transition.

## Assets

`app/src/main/assets/piku_<alertId>/frame_000.webp..` +
`manifest.json`, or `poster.webp` + manifest for
procedural. Shared clips share one folder (on/off
reverse, low-battery thresholds, rest-timer = timer
wind, delivery/ride stages). Pack total 4,615,518 B
WebP (32 folders). Not shipped: alarm 307,480 B,
torch 242,814 B, low_battery_plug 83,164 B (bolt segment
would imply charging; capsules fire only not-charging),
volume+brightness posters 11,600 B.

## Gallery

Pet page: Live/Quick/No-pet sections; Test on every
READY row via production paths (live =
Previews.showPetVariant deterministic producer-state
card -> upsert -> story -> pill -> tap original card;
quick = CapsuleHub.firePreview). PLANNED alarm row has
no button.

## Proof

- Wave: git diff d73e3da IslandCards/IslandWidgets/
  Models = 0 lines; golden
  piku_expandedCharging_petOn_matchesBaseline MD5 =
  card_charging golden (6e09f67c...).
- Tests: PetStoryRegistryTest (catalogue, READY set,
  segments, selector gates, labels, arbitration) +
  PikuPetTest (start contract, LRU) in full suite.
- Design board: goals/.../files/
  Piku-PetSystem-DesignBoard-vc485.png (settle/poster
  pose + face badge per READY alert).
