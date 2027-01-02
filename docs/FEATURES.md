# Features

**Library:** opens on Albums; timeline by day, month or year; grid with 2 to 8 columns (pinch); list view; sort by date taken, date changed, name or size; fast scroll; albums with counts, covers, search and hide; favourites; search with filters (photos, videos, favourites, recent, large, screenshots, camera, downloads, GIFs).

**Organising:** your own tags, batch rename, album groups, and locking single albums behind the main PIN.

**Create:** draw and write on photos (pen, highlighter, arrows, text), collages of 2 to 9 photos, GIFs from photos or from a video.

**Special pictures:** motion photos play, panoramas pan sideways, 360° photos and videos can be looked around.

**Text in pictures:** Search → "Read text in pictures" reads your photos on the phone so search can find words in them. English only.

**With your phone:** open photos and videos from other apps, an optional Calculator or Notes home screen icon, and a favorite photo widget.

**Selecting:** long-press and drag, select a date, select all, invert, fill a range, all photos, all videos, large files, same albums, everything older.

**Actions:** share (optionally without location), move, copy, rename, move to Trash, restore, add to vault, set as album cover.

**Photo viewer:** pinch and double-tap zoom, swipe, rotate, mirror, filmstrip, touch lock, slideshow with effects, details with EXIF and histogram, compare two photos, go to a number or a random photo, save a copy as JPEG, PNG or WebP at a smaller size, editor (crop, rotate, flip, adjust, filters; always saves a copy).

**Video player:** swipe gestures, double-tap skip, speed, aspect, repeat, A-B loop, track choice, subtitle file, frame step and save, a preview strip of frames above the slider, 360° view, sleep timer, screen lock, picture in picture (on by default), video list, jump to time, play next, hold for 1.5×, 2× or 3×, mirror, turn, volume boost, video details.

**Dual gallery:** two album grids on one screen, stacked or side by side; select in one and copy or move into the other. With All files access its Folder view browses any folder.

**Tools:** duplicate and similar photo finder, storage overview, large files, recently viewed (off by default).

**Privacy:** PIN lock that opens as soon as the last digit is typed, optional fingerprint, inactivity lock, screenshot blocking, private vault, decoy gallery, history off by default.

**Looks:** 14 animated themes, light/dark/follow phone, accent colours, animation strength, 4 layouts (Classic, Floating, Explorer, Cinema).

# Known limitations

- Android 11 or newer only.
- No face or object search, map view, cloud sync or backup.
- A locked album is hidden inside this app only. Its files are **not encrypted** and other apps can still read them. Use the private vault for real protection. Names of trashed files still show in Trash.
- The disguised icon changes only the home screen icon and name. Android's app settings still say Aurora Gallery.
- The widget picture is visible to anyone who sees your home screen.
- A photo opened from another app shows only that one photo, without asking for the PIN.
- Text search reads English (Latin letters) only; handwriting and small or slanted text are often missed. Reading a large library takes a long time.
- Motion photo, panorama and 360° support has not been tried with files from real cameras.
- Folders can only be renamed in the Folder view, which needs All files access.
- Without All files access, Android asks for confirmation (per 2,000 files) and moves are limited to the media folders.
- **Speed with very many files:** moving a whole folder within one drive in the Folder view is a single rename and near-instant. Moving or trashing files selected one by one takes a few milliseconds each on the test emulator, so 100,000 files would take several minutes. Copying, and moving between phone and SD card, depend on how much data there is.
- 100,000 real files have not been tested on a phone.
- If the phone switches off during a copy between drives, the source is kept, but a `.aurora-part-…` file may be left in the destination.
- Some video formats depend on your phone's hardware.
- Removing location when sharing works for JPEG, PNG and WebP only.
- The vault cannot open pictures over 100 MB; restore them first.
