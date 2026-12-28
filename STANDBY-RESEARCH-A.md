# StandBy — Deep Research A: Measured Design Spec

**Date:** 2026-12-27 · **Scope:** research/spec only, no code edits
**Tree inspected:** `StandbyCalendarClean.kt` (StandBy section, lines 63–590),
`SenseOverlayUi.kt` + `IslandMotion.kt` (Screen Sense / app motion standard),
`IslandWidgets.kt` `LiquidBackground` (battery wave, lines ~578–700)

---

## 0. Recommendation first (one line)

Ship **one** StandBy surface, opt-in, default **Island Digital** face,
landscape-first but portrait-complete, true-black, red at night, tap-to-wake
(not tap-to-exit), swipe up/down for **3 faces max**, battery as a perimeter
ring day-to-day and the **full-fidelity wave only as a 5-second plug-in /
tap-wake moment** — never a thinned mini-wave living on screen all night.

Everything below is the measured version of that sentence, plus what to
deliberately *not* copy from Apple / Samsung / Pixel / Nothing / clock apps.

---

## 1. What exists today (audit of `StandbyCalendarClean.kt`)

Already right — keep, do not rebuild:

| Thing | Current value | Verdict |
|---|---|---|
| Opt-in | `DEFAULT_ENABLED = false` | ✅ Keep. Never default-on. |
| Host | `DreamService`, inert until wired | ✅ Correct Android route (see §9) |
| Background | `Color.Black` exactly, no gradient/glow/card | ✅ Correct OLED + minimalist contract |
| Tick | minute-aligned, `+30ms` past boundary, no polling | ✅ 1 wakeup/min is the budget |
| Pixel shift | 13-point orbit, ±6dp, steps on minute boundary | ⚠️ Right idea, step too big (§8) |
| Battery bands | `<20 #FF2D55 / 20–50 #FFC107 / >50 #22E570` | ✅ Locked colours, keep |
| Ring | 84dp, stroke 7% (≈5.9dp), track white 14% | ⚠️ Good grammar, too small / no % inside (§5) |
| Type | date 17sp Medium 55%, time 96sp portrait / 120sp landscape SemiBold, battery 16sp, ETA 13sp | ⚠️ Fixed sizes waste big screens, clip risk on small ones (§4) |
| Layout | landscape: time left, battery right, 48dp h-padding; portrait: centred stack, 32dp padding | ⚠️ Direction right, proportions not measured (§3) |
| Dimming | alpha only: night 0.75, full 0.80, night+full 0.55 | ❌ Insufficient, and wrong mechanism on LCD (§7) |
| Tap | `onTap` = exit (`USER_TAP`) | ❌ Backwards vs every reference (§6) |
| Night mode | none (white/green/yellow all night) | ❌ Biggest gap vs Apple (§7) |
| Faces / swipe | none, one face | ⚠️ Add 2 more, no more (§2) |
| Slots | `nextEvent`, `footer` (pet) composable slots | ✅ Right seams, need caps (§5, §10) |

**Critical device fact the current code misses:** the owner's phone,
OPPO K12x 5G (CPH2667), is a **6.67″ IPS LCD, 1604×720, 264ppi, 120Hz**
— not OLED ([OPPO India specs](https://www.oppo.com/in/smartphones/series-k/k12x-5g/specs/),
[GSMArena](https://www.gsmarena.com/oppo_k12x-13237.php)).
Consequences, honestly:

1. `Color.Black` does **not** turn pixels off on his phone. The backlight
   stays on; black is dark grey in a dark room. Alpha-dimming white text
   does not reduce backlight at all.
2. Burn-in risk on his panel is low (LCD image persistence is mostly
   temporary), but **most Island users are on AMOLED** — the spec must
   protect them *and* look right on his LCD. One design, two mechanisms:
   window-brightness override (helps both) + pixel shift / low lit-area
   (protects OLED) + fade-to-black sleep (helps both).
3. Logical size on K12x: 720px ÷ (264/160) ≈ **436dp wide × 972dp tall**
   portrait; **972 × 436dp** landscape. Current fixed 120sp landscape
   clock uses barely half the available width. Fixed sp sizes are the
   wrong tool — §4 gives width/height-derived formulas that also hold on
   a 360dp-wide Galaxy/Pixel.

Screen Sense standard carried over (from `SenseOverlayUi.kt` /
`IslandMotion.kt`): geometry is always a **spring, never a tween**
(Apple calm springs, stiffness 128–264, damping 0.62–0.97 by transition);
press = scale dip on a spring, **no ripple**; entry pop = scale 0.88→1 +
fade, spring damping 0.62 / stiffness 420; content fade is timed off the
geometry spring, never an independent delay; reduced-motion (animator
scale 0) collapses overshoot and caps fades at 90ms. StandBy must feel
like the same hand made it — §6 uses these exact tokens, softened for a
sleep surface (less overshoot, slower settle).

---

## 2. Reference research — what each does, what we take / reject

### Apple StandBy (iOS 17+, the benchmark)
Charging + landscape + still → full-screen glanceable surface for
nightstand/desk/kitchen, designed to be read **from a distance**
([Apple iOS 17 features PDF](https://www.apple.com/mideast/ios/ios-17/a/pdf/iOS_All_New_Features_en-JO.pdf)).
Three views swiped horizontally — **Widgets / Photos / Clocks**; inside a
view, swipe vertically to change style. **Five clock styles: Digital,
Analog, Solar, Float, World**, accent colour personalisable. Widgets view
= two small-widget stacks side by side (calendar, weather, reminders,
music, home), each swiped vertically, long-press to edit. **Night Mode:**
in low light everything dims and takes a **monochromatic red tint** to
avoid sleep disruption. **MagSafe memory:** each charger remembers its
preferred view (bedside = clock, desk = widgets). Non-AOD iPhones dim and
wake on **tap or table nudge**; AOD models can stay lit, with Display
off options (Automatically / 20s / Never). Notifications optional,
preview-on-tap-only for privacy.

- **Take:** landscape-first, horizontal = view / vertical = style gesture
  grammar, red night mode, tap/nudge-to-wake, per-context view memory,
  privacy-first notifications, distance legibility as the design target.
- **Reject:** Photos view (burn-in, privacy, storage permission, size —
  and a photo frame is not an Island feature); 5 clock styles (2 are
  niche: World needs saved cities, Solar needs location maths for a
  pretty arc — see §2.5); widget-stack editing UI (a whole second app
  surface; we have exactly 3 data sources worth showing, §5).

### Samsung AOD
Deepest customisation: dozens of clock faces/colours/sizes, analog /
digital / image / GIF, music + calendar + notification icons, schedules
(Always / Tap-to-show 10s / Scheduled / New notifications), dimmed
lock-screen wallpaper option. Clock now mirrors lock-screen clock style.

- **Take:** schedule + tap-to-show as *options*; music only when playing.
- **Reject:** face gallery sprawl and wallpaper-on-AOD (lit-area and
  burn-in blow-up, glanceability death). Choice is not a feature at 2am.

### Google Pixel AOD / At a Glance
Restraint: time, date, weather, battery %, notification icons, plus
At-a-Glance contextual lines (next event, alerts, boarding pass).
Same clock as lock screen. Off in pocket / Battery Saver / Bedtime.

- **Take:** the *one contextual line* idea — our calendar `nextEvent`
  slot is exactly this; keep it to **one line, ever**. Contextual
  suppression (pocket/face-down/bedtime) as policy.
- **Reject:** weather (needs INTERNET — Island has none, locked rule;
  never fake it).

### Nothing (Glyph / dot-matrix)
Identity through restraint: dot-matrix typography, monochrome, progress
as light (charging meter, timer bar), glance without waking the screen.
Glyph Matrix shows digital clock / battery / sun position as an
always-on toy; long-press cycles Time → Date → Alarm.

- **Take:** monochrome discipline; **progress-as-shape** (our ring is
  this); one gesture cycling a *tiny* set of modes; alarm-next as a
  first-class glance item.
- **Reject:** dot-matrix digits as a main face — beautiful at arm's
  length, poor at 2–3m (dots dissolve, stroke contrast drops). Identity
  must not cost legibility. (An outline face gets the same low-lit-pixel
  benefit with better distance reading, §2.5.)

### Premium / indie clock apps (the cautionary tale)
Current Android StandBy clones compete on **quantity**: 19 faces / 10
fonts, 36 "artisan" faces, 100+ faces, 500+ gradient themes,
glassmorphism, glow, living wallpapers (ocean waves, aurora, petals),
120Hz rendering as a selling point
(e.g. [Lumina](https://play.google.com/store/apps/details?id=com.ApexCreator.deskclock),
[StandBy: Bedside Clock](https://www.appbrain.com/app/standby-bedside-clock/me.rksh.standby),
[Onyx StandBy](https://github.com/caca0638/onyx-standby)).
The good ones converge on the same safety core we already have:
true `#000000`, pixel shift every 60s (Onyx: up to 8dp via
`graphicsLayer`, no layout pass), red/amber night mode capped ~9%
luminance, no idle animation loops, refresh-rate cap at 60Hz.
Onyx's **Hollow Outline** face claims ~75% fewer lit pixels — worth
stealing the *principle*.

- **Take:** 60s shift cadence, night luminance cap, no-idle-render rule,
  outline = low lit-area, 60Hz cap (never hold 120Hz for a clock).
- **Reject:** face/theme galleries, glass/glow/gradient on an all-night
  surface (burn-in with extra steps — current code comment is right),
  weather/photos/pomodoro scope creep, subscriptions. Island StandBy
  wins by being the *calmest* surface, not the busiest. Minimalist UI,
  no unnecessary text — locked rule, and here it's also physiology.

### Glanceable psychology (why the numbers in §3–§4 are what they are)
- **One focal point.** Salience is zero-sum; peripheral vision decides
  where to look and is exquisitely motion-sensitive. Ambient looping
  animation steals attention perpetually → at night, motion = wakefulness.
  Hence: no colon pulse, no looping wave, no pet loop (§6, §10).
- **Working memory ≈ 3–4 chunks.** StandBy shows exactly 3: **time,
  date, battery**. A 4th chunk (next event *or* alarm *or* media) is
  allowed only when it is *the* most relevant thing, one line, smaller.
- **Bigger, wider, non-condensed type wins at a glance**
  ([NN/g glanceable typography](https://www.nngroup.com/articles/glanceable-fonts/));
  crowded displays measurably slow glance reading. Hence tabular,
  non-condensed numerals, generous leading, nothing within 18dp of the
  digits.
- **Distance rule:** text ≈ 1 inch tall per 20ft of viewing distance
  for reliable detection. Bedside glance ≈ 1–3m. A 120sp digit has
  ~13mm cap height (120dp em ≈ 19mm) → comfortable to ~3m; 96sp
  (~10.5mm) to ~2.4m. Landscape on K12x can afford 150sp+ (~16mm,
  ~3.8m) — use it.
- **Clock-watching anxiety:** seconds ticking and a bright always-lit
  clock measurably worsen sleep perception. Seconds **off** by default;
  optional fade-to-black after settling (§7) is a feature, not a bug.
- **Recognition over recall:** fixed positions. Time always in the same
  place per orientation; the user should find it with eyes half-open,
  from memory of *place*, not by scanning. Pixel shift must stay below
  the threshold where place-memory breaks (§8).

---

## 3. Layouts (measured)

Design canvas: responsive, derived from `BoxWithConstraints`.
Reference sizes: K12x landscape 972×436dp, portrait 436×972dp;
typical AMOLED 800×360dp landscape / 360×800dp portrait.
Safe margins: **≥40dp landscape sides** (punch-hole + shift headroom),
**≥28dp portrait sides**, ≥24dp top/bottom. Nothing interactive within
24dp of any edge (system gestures, case lips, stand clamps).

### 3.1 Landscape (primary — bedside/desk, Apple grammar)
Two zones, ratio **62 : 38**, vertically centred as one group:

```
┌──────────────────────────────────────────────────────────────┐
│  48dp                                              48dp      │
│        Tuesday, 30 Dec                    ╭───────╮          │
│        9:41                               │  82%  │  ← ring  │
│        [one quiet line: alarm/event]      ╰───────╯          │
│                                           82% · Charging     │
│                                           ~24 min to full    │
└──────────────────────────────────────────────────────────────┘
        └──── time zone (left-aligned) ────┘ └─ battery zone ─┘
```

- Time block left-aligned, its left edge at 48dp; date above time
  (gap 6dp), quiet line below time (gap 14dp).
- Battery zone centred in its 38%: ring (§5), battery text 10dp below
  ring, ETA 4dp below that. Ring + text read as one chunk.
- Whole group optically centred: shift group up 8dp from true centre
  (landscape stands tilt back; true centre reads low).
- Pet bay, if enabled, is carved from the *battery zone's* lower area
  or below the quiet line — never from the time zone, never overlapping
  ring/wave (§10).

### 3.2 Portrait (complete, not an afterthought)
Apple StandBy is landscape-only; Android users charge upright on desks
and in docks, and the current code already stacks portrait. Keep it —
it's a differentiator — but measure it:

```
┌────────────────────────┐
│                        │  ← top spacer 18% of height
│     Tuesday, 30 Dec    │
│         9:41           │
│   [quiet line, 1 max]  │
│                        │  ← gap 40dp
│         ╭─────╮        │
│         │ 82% │        │
│         ╰─────╯        │
│      82% · Charging    │
│      ~24 min to full   │
│                        │  ← footer/pet slot, bottom 64dp zone
└────────────────────────┘
```

- Group starts at 18% height (not centred — portrait clock high reads
  like a lock screen, and leaves the bottom third calm/black for
  burn-in spread + pet footer).
- Date → time gap 6dp; time → quiet line 14dp; quiet line → ring 40dp;
  ring → battery text 10dp; → ETA 4dp.
- Stacked face (§2.5 face 3) is portrait's hero: HH over MM fills the
  width and the 18% start becomes 12%.

### 3.3 Info view (horizontal swipe, §6)
Second page, same grid, replaces time zone content only (battery zone
stays — place memory): next alarm, next calendar event, media if
playing, notification **icons only** (max 5, 20dp, monochrome, no text,
no counts — privacy, Apple preview-on-tap rule). If nothing qualifies,
the page does not exist (swipe does nothing; no empty-state text).
No weather, no photos, no widgets grid. Ever. (No INTERNET.)

---

## 4. Typography (measured, formula-driven)

Font: `IslandFont` (app standard). Numerals **tabular** (`tnum`) —
non-negotiable: proportional digits make the clock width breathe every
minute, which peripheral vision reads as motion. Colon same width every
minute; no AM/PM on the big clock (date line + 24h setting carry it —
current code already does this, keep).

| Element | Landscape | Portrait | Weight / alpha (day) |
|---|---|---|---|
| Time (Digital) | `clamp(120sp, 0.34 × heightDp, 168sp)` → K12x ≈148sp, 360dp-tall phone ≈122sp | `clamp(88sp, 0.30 × widthDp, 132sp)` → K12x ≈131sp, 360dp phone ≈108sp | SemiBold, 100% |
| Time (Stacked HH/MM) | n/a (falls back to Digital) | `clamp(120sp, 0.42 × widthDp, 180sp)`, line-height 0.92 | SemiBold, 100% |
| Analog dial | diameter `0.62 × heightDp`, cap 260dp | diameter `0.72 × widthDp`, cap 300dp | ticks 2dp, hands §2.5 |
| Date | 19sp | 18sp | Medium, 55% |
| Quiet line (alarm/event) | 16sp, 1 line, ellipsis | 15sp, 1 line, ellipsis | Medium, 70% |
| Ring % (inside ring) | 30sp | 28sp | SemiBold, band colour |
| Battery text | 16sp | 16sp | Medium, 85% |
| ETA | 13sp | 13sp | Regular, 50% |

Rules:
- Width guard: measured text width of `12:45` (widest common case,
  tabular) must be ≤ time-zone width; if a locale/font breaks it,
  scale down in 4sp steps, never ellipsize the time, never shrink
  below 88sp landscape / 80sp portrait (below that it stops being
  StandBy and becomes a lock screen).
- Seconds, if user enables: 0.32× time size, baseline-aligned,
  tabular, alpha 60%. Enabling seconds changes tick to 1s — warn in
  settings copy (one line) that it costs wakeups; default off.
- Letter-spacing: time −0.01em (tight, premium), date/quiet +0.01em.
- No text smaller than 13sp anywhere. No uppercase shouting; date in
  sentence case ("Tuesday, 30 Dec" — current format, keep).

---

## 5. The 3 faces (max, minimalist) + battery grammar

Apple ships 5; Samsung ships dozens; clones ship 100. We ship **3**,
each earning its place by a different *job*, not a different costume:

1. **Island Digital** (default) — §3 layout. The glance face.
   Accent choice limited to 4 clock colours: **White `#FFFFFF`,
   Warm `#FFB340`, Ice `#A8D8FF`, Rose `#FF8FA3`** — picked in settings
   or long-press, stored per orientation. No colour wheel, no gradient.
   (Battery band colours are never user-overridden; they mean something.)
2. **Halo Analog** — minimal dial: 12 ticks (hour ticks 10dp×2.5dp,
   quarter ticks 14dp×3dp, alpha 35%/60%), no numerals, hour hand
   0.52R width 7dp round cap, minute hand 0.78R width 5dp, **no second
   hand** (motion + anxiety), centre dot 8dp band colour. The **battery
   ring becomes the dial's outer perimeter arc** (same stroke, same
   band colour, same −90° start) — one shape, two readings, zero extra
   lit pixels. Date + quiet line under dial; % inside dial lower third
   at 22sp. This is the desk face — time *shape* over time *digits*.
3. **Quiet Stack** — HH over MM, huge (§4), date above, battery as a
   **thin horizontal bar** under MM (width = HH width, height 4dp,
   radius 2dp, track white 12%, fill band colour) + `82%` right-aligned
   16sp. Portrait hero; in landscape it auto-falls-back to Digital
   (stacked digits waste landscape width). Lowest lit-area of the three
   in outline weight option — offer **Outline** as a weight toggle on
   Digital/Stack (stroke-only numerals, ~75% fewer lit pixels per Onyx's
   measurement), not as a 4th face.

Rejected, with reasons (so they don't creep back): Solar (location,
pretty but low-information), World (niche, needs city management),
Float/gradient (glow, burn-in), Flip (split line hurts legibility,
animation every minute), Dot-matrix (distance legibility), Nixie/LED/
retro (costume, not calm), Photo (privacy/burn-in/permission).

### Battery ring (day-to-day grammar)
- Diameter: landscape **132dp**, portrait **120dp** (up from 84dp —
  at 84dp the ring reads as an icon; at 132dp it reads from the pillow
  and can hold the % inside, deleting one text line).
- Stroke 8dp round cap; track white 12% day / red 18% night;
  arc from −90°, sweep = pct × 3.6°, band colour.
- Inside: `%` number only (30/28sp SemiBold band colour); the word
  state ("Charging / Full / Plugged in") stays as the 16sp line below —
  current `batteryText` strings keep, minus the duplicated number:
  `Charging`, `Full`, `Plugged in`. ETA line unchanged, never invented
  (current `etaText` guards keep).
- Arc animates **only** when pct changes: spring damping 0.9,
  stiffness 180, ~600ms settle. No shimmer, no pulse, no charging
  bolt animation loop. A static bolt glyph 16dp above % inside ring
  while charging, alpha 80% — shape, not motion.

### Battery WAVE — never sacrifice (locked rule, applied)
The wave (`LiquidBackground`) is locked: fill = pct × height (min 24dp,
full ≥98%), **amplitude 12dp (6dp ≥98%), back sine 2 wavelengths, front
sine 3 wavelengths phase ×0.9 reversed +1.2rad raised 4dp amp ×0.7,
50s phase loop, surface stroke 2.5dp, 7 bubbles, 720ms band cross-fade**.
StandBy obeys it absolutely:

- **No mini-wave.** A thinned/shrunk wave as a StandBy decoration is
  exactly the banned sacrifice. If the wave appears, it appears at full
  spec in a reserved zone; if the zone can't hold it, the wave doesn't
  appear and the ring carries battery alone. Ring ≠ wave substitute;
  they are different grammars (perimeter arc vs liquid fill) and the
  code already treats them so (`IdlePillDesign` note).
- **When:** wave is the **plug-in moment** (Charging Cinema already owns
  this) and a **5-second tap-wake / pct-milestone (25/50/75/90/100)
  moment** inside StandBy: full-width bottom reservoir, height
  **96dp landscape / 120dp portrait**, clock group shifts up on a spring
  to clear it — **clock shrinks/moves, pet bay collapses, wave geometry
  untouched**. After 5s it settles: surface line remains as a static
  2.5dp stroke at fill height for 1s, then fades out; ring resumes.
- **Why not all night:** a continuously moving liquid surface is
  peripheral motion in a dark bedroom (sleep), a permanent animation
  loop (wakeups/heat — Onyx/Lumina both advertise *no* idle rendering),
  and a large lit area (burn-in). The wave's power is that it's alive;
  alive all night is the opposite of StandBy. Moment, not wallpaper.
- **Night:** wave moment renders in night-red monochrome (§7) —
  *colour* adapts, **amplitude/wavelengths/stroke/bubbles do not**.
  Band meaning at night is carried by fill height + % text.
- **100%:** amplitude 6dp per existing spec, bubbles stop, wave moment
  plays once on reaching full, then StandBy goes quietest (§7 dim).

---

## 6. Interactions + animation (butter-smooth, sleep-safe)

Gesture grammar mirrors Apple's mental model (users arrive pre-trained):

| Gesture | Action | Notes |
|---|---|---|
| Single tap | **Wake / brighten** to day alpha for 8s, wave moment if charging | Never exit. Current tap-to-exit is reversed. |
| Double tap | Fade to true black (sleep), tap/nudge wakes | The "I'm asleep now" gesture |
| Swipe ↑ / ↓ | Cycle 3 faces | Vertical = style (Apple) |
| Swipe ← / → | Clock ⇄ Info view (§3.3) | Horizontal = view (Apple); no-op if Info empty |
| Long-press (500ms) | Edit sheet: face, clock colour, outline, night schedule | Spring pop, Screen Sense pill styling; auto-dismiss 6s |
| Edge swipe / power / unplug / pick-up-to-portrait* | Exit | *Only if user enabled "landscape only"; default portrait is a valid StandBy (§3.2), so pick-up exits only on unplug |

Motion tokens (IslandMotion family, softened):
- Face change: outgoing scale 1→0.96 + alpha→0 over 220ms ease-in;
  incoming from swipe direction, offset 28dp, spring **damping 0.86,
  stiffness 300** (pet spring-C family), alpha 0→1 timed off spring
  (~55% settle). Parallax between time/battery zones 0.12 — depth
  without drift. Interruptible: a second swipe mid-flight retargets,
  never restarts (spring rule).
- Minute change: **only changed digits roll** vertically 0.18em,
  spring damping 0.92, stiffness 260, ~420ms; unchanged digits,
  colon, date perfectly still. No colon blink. Ever.
- Entry (plug-in / Dream start): from black, group alpha 0→1 480ms
  ease-out + scale 0.97→1 spring damping 0.9 / stiffness 220.
  Cinema hands off to StandBy by crossfade, not a cut.
- Brighten/dim (tap wake, night transitions): alpha + window
  brightness tween **900ms ease-in-out** — slow enough to not startle
  a half-asleep eye. Night-mode colour crossfade 1200ms.
- Press feedback: scale dip 0.98 on the tapped zone, spring per
  Screen Sense `sensePress`, no ripple, no haptic (bedside silence;
  haptic only on long-press edit open, one soft tick, if system
  haptics on).
- Reduced motion: all springs → critically damped fast settle, digit
  roll → crossfade ≤90ms, wave moment → static fill (geometry intact,
  phase frozen), pet cameo off.
- Frame budget: **zero infinite transitions** in steady state. One
  redraw/minute. Wave/pet moments are the only animated windows and
  they self-terminate. Cap refresh at 60Hz in Dream window; never hold
  120Hz for a clock (heat next to a pillow, battery, panel wear).

---

## 7. Night mode + dimming (the biggest current gap)

Apple's red night mode exists for physiology: blue/green light
suppresses melatonin; long-wavelength red minimally does, and red
sub-pixels degrade slowest on OLED. Current StandBy shows white +
green/yellow band all night at alpha 0.75 — on the owner's LCD that's a
grey-glowing rectangle with a green ring. Fix in three layers:

1. **Colour:** night = **monochromatic red**. Clock/date/quiet/ring/%
   all `#FF3B30` family at graded alphas (time 100% of night level,
   date 55%, quiet 65%, track 18%). Band hue is *suspended* at night —
   arc length + % carry the meaning; a green ring at 3am helps no one.
   Trigger: ambient light sensor below ~5 lux sustained 10s (hysteresis
   ±, no flicker) **or** user schedule (default 23:00–06:00, editable)
   **or** both (default: schedule OR dark, whichever first; light
   above 20 lux exits night even inside schedule — desk lamp wins).
   Crossfade 1200ms (§6).
2. **Brightness:** alpha alone is not dimming. Set **window brightness
   override**: day = system, evening (dark room, pre-night) 0.08,
   night **0.02**, sleep-fade 0.0. Combined with alpha caps: day 1.0,
   night content alpha 0.85 of red (red at low window brightness is
   already dim; stacking alpha 0.55 *and* brightness 0.02 makes it
   unreadable — current `DIM_ALPHA 0.55` is retired in favour of this
   pair). Dream host `screenBright=false` stays.
3. **Sleep fade (optional, default ON in night):** after **10 min**
   untouched in night mode, fade to true black over 3s. Tap, nudge
   (accelerometer jolt > threshold, debounced), alarm firing, or
   pct-milestone wakes to night level for 8s. This is Apple's
   dim-and-wake + the clones' "night sleep" — and on LCD it's the only
   way the backlight glow actually goes away. Settings: Off / 5 / 10 /
   20 min. At 100% battery, sleep-fade delay halves (nothing to watch).

Day dimming: full battery alpha 0.8 (current) keep; low battery
(<20%) does **not** brighten or pulse — red band + % is enough; a
charging phone at 15% at night is still a bedroom.

---

## 8. Burn-in / panel protection (OLED users + LCD honesty)

- **Pixel shift:** keep minute-cadence stepping (hidden inside the
  minute redraw, zero extra wakeups) but shrink the step: current orbit
  jumps up to ~4.2dp between consecutive points — visible if watched,
  and it breaks place-memory. New spec: **Lissajous drift, ±5dp max,
  ≤1.5dp per minute step, 60-minute full cycle**, applied via
  `graphicsLayer` translation (no layout pass, Onyx-proven). Centre
  visited regularly; no offset repeats within 30 min. ±5dp at 264ppi
  ≈ ±8px — enough to spread glyph-edge wear across ~16px of panel
  while staying invisible. (Idle pill's proposed 1–2px shift is a
  different surface with a different budget; StandBy's whole screen is
  static for 8h, it earns the bigger orbit.)
- **Lit-area budget:** day APL (average picture level) target **<8%**,
  night **<3%** (red only, one sub-pixel channel). Digital face at
  §4 sizes on black ≈ 4–6% — inside budget. Outline weight ≈ 1.5%.
  Analog ≈ 2%. Anything with gradients/glow/photos blows this — banned
  already.
- **Brightness is the multiplier:** degradation accelerates with
  luminance; §7's window-brightness caps are burn-in protection, not
  just sleep protection. Never run StandBy at system brightness in a
  dark room.
- **No static chrome:** no logos, no "Mohnish Island" watermark, no
  persistent icons, no status bar (Dream fullscreen). The quiet line
  and ETA change/disappear — good. Date changes daily — good.
- **LCD truth in settings copy (one line, simple English):**
  "StandBy is darkest on AMOLED screens. On LCD it still dims and
  fades to black at night." No false OLED promises to LCD users —
  brutally honest, and it pre-empts the 1-star "black isn't black".

---

## 9. Hosting / policy (so design survives contact with Android)

- **DreamService is the correct host** — Android's interactive
  screensaver launched when charging + idle/docked
  ([Android DreamService reference](https://developer.android.com/reference/android/service/dreams/DreamService)):
  `setInteractive(true)` (we need swipe/tap), `setFullscreen(true)`,
  `setScreenBright(false)`. User picks it in system Screensaver
  settings; our settings page deep-links there with a 2-step guide
  (popup, not toast — locked rule). Current inert `StandByDreamService`
  is the right skeleton.
- **MagSafe-memory equivalent, honestly:** Android cannot reliably ID
  individual chargers. Proxy memory keys: **orientation + plug type
  (AC / USB / wireless)** → remembered face + view. Bedside AC
  landscape = Digital; desk USB portrait = Stack/Info. Label it
  "remembered for this charging setup", never claim per-charger magic.
- **Entry policy:** opt-in toggle (default OFF) + Dream selected.
  Optional "also when charging + locked + landscape" lock-wake path
  reuses `shouldShow` logic — but Dream-first; overlay-over-lockscreen
  clones need scary permissions and break on ColorOS. Do not chase it.
- **Exit policy:** unplug, call, alarm UI, user edge-swipe/power.
  Call always wins (current `callActive` gate keep). OTP/payment/call
  content **never** renders in StandBy (pet selective-scope rule
  applies to the whole surface: no private content on a bedside
  billboard). Notification icons only, no text (§3.3).
- **Power:** 1 wakeup/min steady state; sticky battery read on tick
  (current approach keep); light sensor only sampled on minute tick +
  tap (no continuous listener); accelerometer nudge only in
  sleep-fade state, low-rate. No INTERNET, no new permissions beyond
  what Dream hosting needs. Shizuku: not involved, ever (one-time-grant
  rule — StandBy needs no grant at all).

---

## 10. Pet cameo (optional, default OFF)

Piku on StandBy is a delight risk and a sleep/burn-in risk. Spec it as
a **cameo, not a resident**:

- Default OFF, separate toggle under Pet page (Max/Mini selectors
  unchanged — StandBy cameo is not a third pill design).
- Appears only on: plug-in (with wave moment), tap-wake (max 1×/30min),
  reaching 100%. **6–8s full sequence** (object static right, pet
  travels from left — locked composition; in StandBy the "object" is
  the battery ring/wave reservoir), then pet settles to sleep pose
  2s and fades out completely. No loop, no idle breathing all night,
  no corner sticker (locked: never corner/small-prop pet).
- Bay: reserved 96dp-tall strip above wave reservoir / below quiet
  line; **pet bay collapses first** when space is tight — clock second,
  wave never (§5). At night: red-silhouette render or no cameo
  (user choice, default silhouette at 40% night alpha).
- Frequency cap hard: ≤4 cameos/hour, none in sleep-fade, none
  00:00–05:00 unless tap-woken. A pet that wakes the owner is a bug.

---

## 11. Settings surface (minimalist, one page)

StandBy gets **one settings page**, no Home button (Screen Sense
precedent: inbuilt feature, on/off in Features — unless owner promotes
it; decision §13). Rows, simple English, no extra text:

1. StandBy on/off (+ "Set as screensaver" deep-link button when on)
2. Face: Digital / Halo / Stack (live preview = production render,
   same composable, scaled — preview-must-equal-production rule)
3. Clock colour: 4 swatches · Outline weight toggle
4. Night mode: Auto / Schedule / Off (+ schedule times if Schedule)
5. Fade to black at night: Off / 5 / 10 / 20 min
6. Show seconds: off default · 24-hour: follow system default
7. Pet cameo: off default (only if pet enabled)
8. One-line LCD honesty note (§8) where relevant

No sliders for brightness/alpha/shift — those are spec'd, not user
homework. Important states (Dream not selected, permission missing)
are popups with cross dismiss, never toasts (locked rule).

---

## 12. Acceptance checklist (phone verdict gate)

- [ ] K12x landscape: time ≥140sp, readable at 3m in dark room;
      portrait Stack fills width, no clipping at `12:45`
- [ ] 360dp-wide AMOLED: Digital ≥108sp portrait, ring 120dp,
      nothing within 24dp of edges, punch-hole clear in both
      landscape directions
- [ ] Night: red monochrome, window brightness 0.02, no green/yellow
      anywhere, wave moment red with **unchanged amplitude/geometry**
- [ ] Wave moment: full `LiquidBackground` spec values verified
      (amp 12/6dp, 2+3 wavelengths, stroke 2.5dp, 7 bubbles) —
      measured, not eyeballed; clock moved, wave did not shrink
- [ ] Steady state: 1 redraw/min, zero infinite animations
      (Layout Inspector / recomposition count), 60Hz cap held
- [ ] Pixel shift: ≤1.5dp/min step, ±5dp bound, invisible over
      10 watched minutes, place-memory intact half-asleep
- [ ] Tap wakes (never exits), double-tap sleeps, swipe ↑↓ faces,
      ←→ Info, long-press edit; every animation interruptible
      mid-flight without jump
- [ ] Sleep-fade 10min → black; tap/nudge/alarm wakes; LCD backlight
      glow gone in fade state on K12x
- [ ] Call / OTP / payment never render; notification icons only
- [ ] Pet cameo: ≤8s, caps honoured, bay collapses before clock,
      wave untouched; default OFF verified on fresh install
- [ ] Reduced motion: no overshoot, no roll, wave static-geometry
- [ ] Fresh install: StandBy OFF, no prompt, no toast anywhere

---

## 13. Decisions for owner (3, with recommendation)

1. **Faces:** Digital + Halo Analog + Quiet Stack (recommended) —
   or drop Analog for a Solar arc? *Recommendation: keep Analog;
   Solar is pretty, Analog is useful, and Halo reuses the ring.*
2. **Sleep-fade default:** ON at 10 min in night mode (recommended,
   saves LCD glow + OLED + sleep) — or always-lit like AOD iPhones?
   *Recommendation: ON; tap-wake makes it costless.*
3. **Placement:** Features-page toggle + one settings page, no Home
   button (recommended, Screen Sense precedent) — or major-feature
   Home page? *Recommendation: Features; StandBy is a night surface,
   not a daily destination. Promote later if users demand it.*

---

## Sources

- Apple StandBy: [iOS 17 features PDF](https://www.apple.com/mideast/ios/ios-17/a/pdf/iOS_All_New_Features_en-JO.pdf) ·
  [TWiT setup guide](https://twit.tv/posts/tech/how-set-and-use-iphone-standby-mode-widgets-photos-and-clocks)
- Samsung/Pixel AOD: [AOD setup guide](https://marion-phone-repair.pages.dev/blog/phone-notification-led-always-on-display/) ·
  [AOD explained](https://www.webidroid.com/android/what-is-always-on-display-on-android/) ·
  [Samsung/Pixel/OnePlus AOD](https://bestusefultips.com/always-on-display-samsung-pixel-oneplus/)
- Nothing Glyph: [Timepiece Glyph Toys](https://play.google.com/store/apps/details?id=com.arunk140.timepiece&hl=en-us&gl=us)
- Premium/clone clock apps: [Lumina](https://play.google.com/store/apps/details?id=com.ApexCreator.deskclock) ·
  [Onyx StandBy](https://github.com/caca0638/onyx-standby) ·
  [StandBy: Bedside Clock](https://www.appbrain.com/app/standby-bedside-clock/me.rksh.standby) ·
  [StandBy Mode: Clock & Widgets](https://play.google.com/store/apps/details?id=br.com.zetabit.ios_standby&hl=en_IN)
- OLED burn-in / night red: [OLED bedside burn-in](https://always-on-timer.netlify.app/blog/oled-bedside-clock-burn-in) ·
  [Pixel/iPhone burn-in protections](https://www.oledburncare.com/guides/pixel-iphone-burn-in)
- Glanceable type/psychology: [NN/g glanceable fonts](https://www.nngroup.com/articles/glanceable-fonts/) ·
  [Display design 101](https://naemsp.org/wp-content/uploads/2026/02/EMS-Protocols_Display-101.pdf)
- Android hosting: [DreamService reference](https://developer.android.com/reference/android/service/dreams/DreamService)
- Owner device: [OPPO K12x 5G specs](https://www.oppo.com/in/smartphones/series-k/k12x-5g/specs/) ·
  [GSMArena K12x](https://www.gsmarena.com/oppo_k12x-13237.php)
- In-tree: `StandbyCalendarClean.kt`, `SenseOverlayUi.kt`,
  `IslandMotion.kt`, `IslandWidgets.kt` (`LiquidBackground`)
