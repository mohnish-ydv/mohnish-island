# QA v4.2.82 (vc509) — local only, NO GitHub

Payment QR app selector full rebuild (owner screenshot: truncated
names, generic letter circles, clutter grid):
- Hero glass card: payee avatar initial, UPI PAYMENT label, payee
  name, big amount (or "Enter amount in the app"), VPA chip with
  Copy, note.
- App list: full-width 68dp rows, REAL installed app icon from
  PackageManager (rounded 46dp), full name up to 2 lines — no
  truncation like "Phon…/Goog…", chevron, staggered motionEnter,
  press scale. Fallback letter tile only if icon load fails.
- Safety line with lock glyph; warnings amber cards unchanged.
- Never auto-pay: tap hands payment to chosen app only.
- Copy/Save/Again pills unchanged below (already clean).
- Other scanner result cards audited: titled action card + primary
  pill already meet standard; no change needed.

Build: assembleRelease signed same key, arm64 (-Pabi=arm64) +
universal. INTERNET permission count 0 both (manifest strings).
Phone verdict gates: real icons render, names full, hero feel.
