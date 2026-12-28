# ColorOS Notes → Mohnish Island Notes HUD

Reference features (owner-supplied ColorOS Notes), priority by
daily usage / need. Implementation follows this order; anything
not honestly feasible in an overlay HUD (no INTERNET, no cloud)
is listed at the end, never faked with a dead button.

## P0 — core writing (every note, every day)
1. Note list: cards, title, date, preview, search, sort, Bin
   (delete is never final), empty state, new note.
2. Editor: title + date, multi-line body, autosave, Done,
   back, undo / redo, word count.
3. Checklist / to-do: tick items, Enter continues, progress.
4. Format sheet (Aa): Title / Subtitle / Heading / Body /
   Note paragraph styles; Bold / Italic / Underline /
   Strikethrough / Highlight; bullet / numbered / checklist;
   indent; alignment; font; size; text colour. Selection-aware.
5. Pin (to top) + Pin to island (existing live pill).
6. Delete → Bin, restore, delete forever, Undo.

## P1 — capture & organise (weekly)
7. Add sheet (+): Photos, Camera, Doodle (existing Draw HUD),
   Spreadsheet (table block), Files. Scan documents EXCLUDED
   by owner order (toolbox scanner already exists).
8. Voice note: record sheet, live waveform, 5:00 cap,
   pause/resume, playback with waveform + progress.
9. Menu (⋯): Find in note (highlight + next/prev), Skins,
   Set reminder (Scheduled Pins engine), Move to folder,
   Lock, Add to Home (pinned shortcut), Settings, Share,
   Duplicate, Delete.
10. Folders + filter chips; skins tint list card + editor.

## P2 — smart / safety
11. AI pen → on-device Smart pen (no INTERNET in this app,
    cloud AI impossible honestly): suggest title, extractive
    summary, clean up spacing/caps, lines → checklist,
    extract links / phones / dates.
12. Lock: 4-digit PIN, note payload AES-GCM encrypted at
    rest (PIN-derived key); locked notes hide title/body in
    list + search. No biometric (no library; PIN only).
13. Notes settings: default skin, sort order, checklist
    progress toggle.

## Excluded honestly
- Scan documents inside Notes (owner: toolbox scanner exists).
- Cloud AI writing / AI summarise / translate (app has no
  INTERNET permission by locked rule; on-device Smart pen
  covers the local subset).
- Biometric unlock, cloud sync, collaboration, handwriting
  recognition / AI pen stroke beautify, PDF export of a note,
  note widgets, lock-screen notes, reminder date/time picker
  beyond chips (+1h / tomorrow 9am / daily 9am), spreadsheet
  formulas (table block is values-only, max 6 cols).
- Voice transcription (no speech model bundled; audio note
  itself is real).
