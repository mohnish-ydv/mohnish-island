# Glow / Motion Analysis

## After-scan text highlight — dark slab (2026-12-27)

Measured from the Breeno recording
(`user/media_library/video/0b/0bd72a…bbe1.mp4`, 862×1920, 30fps)
against ours (`user/media_library/video/cb/cbe6e1…ab76.mp4`).

### Breeno, measured

- Per-line **dark slabs**, not a colour highlight: fill
  **RGB(34, 35, 42)** — ≈28% black over the blurred surround
  (surround measured 47, 51, 57; slab interior 34, 35, 42,
  identical to the untouched page background).
- Corner radius **6–10px**, left padding **12px**
  (slab x=27–699 for glyphs x=34–687 on the sampled line;
  slab y≈729–777 for glyphs y=740–769).
- Text contrast inside slab **10.7:1** (glyph max 232, 233, 242
  on 34, 35, 42). Slabs cover **~43%** of the page.
- Surround is blurred (icons/logo are blobs) and washed
  ~6% white; slab interiors stay pixel-sharp, original
  colours kept (blue links, bold).
- Slabs **appear in one step** when the scan completes —
  no fade, no scale, no stagger.
- Selected line only: muted rose **RGB(205, 120, 124) at
  ~0.30 alpha** inside the slab (34, 35, 42 → 84, 61, 64;
  glyphs 221, 198, 204, still readable), tight to the glyph
  box so a dark slab rim remains. Pins are the same rose.

### Ours before

- No slabs; clean page, selection = vivid pink
  `FF5CA8` at 0.50 alpha over the line.
- Text contrast **5.6:1** — half of Breeno's; text washed out.
- Share/search/edit dismissed the scan; text-share chooser
  opened under the full-screen overlay (repeated taps,
  nothing visible).

### Implemented

Constants in `SenseScanLogic.Highlight`, drawing in
`SenseOverlayUi.SenseResultOverlay`:

- Surround: screenshot blurred (downscale ×12, bilinear
  upscale, computed once per result) + white wash 0.06.
- Every text line: slab fill `0xFF22232A` (34, 35, 42),
  pad 4.4dp (≈12px) × 4dp, radius 3dp (≈8px), sharp
  original line re-drawn inside (1px bleed), slab fill
  visible in the padding. One-step appearance with the
  Done state; no animation.
- Selection: rose `0xFFCD787C` at 0.30, pad 1dp, radius
  3dp, inside the slab; pins/crosshair/active crop handle
  use the same rose. Crop interior re-drawn sharp.
- Persist-until-X: share/edit/search/entity/UPI actions
  hide the overlay (attached, invisible, non-touchable,
  state kept) and re-show the same scan when the scanned
  app returns to foreground (accessibility window events
  + 600ms cached-foreground poll; 4s no-show safety
  re-show). Only X / Back on the scan dismisses.
  Crop share/edit intents are prepared on IO and launched
  on the main thread; repeat taps while hidden do not
  stack choosers.

### Known risk

- Slab fill is the measured dark colour. On a light page
  the padding will read as a dark frame around a light
  line box; Breeno's light-page slab is unmeasured
  (recording is a dark page). Phone verdict needed.
- OCR rects that clip glyph edges would show slab fill
  against the glyph; 1px bleed mitigates, not eliminates.
