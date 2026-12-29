# Phase 9 — Memory stories and non-destructive editing

## Implemented source

- **Memory stories:** both “On this day” and monthly memories use an auto-advancing reel with
  animated pan and zoom. The full-screen story viewer wraps in either direction, advances every
  four seconds, supports tap-side navigation, hold-to-pause (resume on release when it was playing),
  a play/pause button, and an animated downward swipe to close.
- **Story visibility:** memory queries continue to exclude locked and trashed photos. An open story
  is closed if its contents become hidden while the locked folder is locked.
- **Editor preview:** crop, 90-degree rotation, brightness, contrast, saturation, and filters render
  into an in-memory bitmap using the same transformation code as Save. Preview decoding is capped
  to a smaller bitmap and slider updates are coalesced. No preview file is written.
- **Non-destructive Save:** Save writes a uniquely named JPEG under app-private `edited-copies`,
  returns a new local `MediaItem`, and inserts it with Room conflict `ABORT`. The view model rejects
  a candidate with the source ID or source path, and duplicate Save taps are disabled while writing.
- **Compressed-photo honesty:** compressed Telegram photos are labeled **Posted**, not **Captured**,
  in the viewer header, info sheet, and editor. The existing warning explicitly says that only the
  posting date exists and no EXIF metadata is available.

## Validation performed in this workspace

- Tree-sitter grammar parsing passed for all changed/new Kotlin files.
- XML parsing and `git diff --check` passed.
- Added pure Kotlin regression tests for story wraparound, edit validation, and the distinct-copy
  identity/path guard.

These are static checks, not Android compilation or runtime validation.

## Device acceptance still required

No Java runtime, Android SDK, Gradle build, emulator, or physical device is available in this
workspace. The new JUnit tests, Compose gestures, bitmap rendering, Room insertion, and playback
smoothness have **not** been executed.

1. Open Albums and play both memory reels. Confirm automatic advancement, continuous pan/zoom,
   tap-side previous/next navigation, hold-to-pause/release, and swipe-down dismissal without
   dropped frames or a visible edge during motion.
2. Lock or trash a photo while its story is open and confirm it cannot remain visible. Confirm the
   reels still exclude locked and trashed entries after unlocking and syncing.
3. Edit crop, rotation, every adjustment, and every filter. Confirm the dialog preview changes and
   that Cancel creates no file. Save and verify a new library item and JPEG while the original
   item, original bytes, and original path remain unchanged. Repeat Save to confirm no replacement
   or duplicate-write race occurs.
4. Open a compressed Telegram photo and verify that its date is labeled as the posting date and
   that the info sheet and editor both state that EXIF is unavailable.
