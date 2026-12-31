# Features

**Library:** timeline by day, month or year; grid with 2 to 8 columns (pinch); list view; sort by date taken, date changed, name or size; fast scroll; albums with counts, covers, search and hide; favourites; search with filters (photos, videos, favourites, recent, large, screenshots, camera, downloads, GIFs).

**Selecting:** long-press and drag, select a date, select all, invert, fill a range, all photos, all videos, large files, same albums, everything older.

**Actions:** share (optionally without location), move, copy, rename, move to Trash, restore, add to vault, set as album cover.

**Photo viewer:** pinch and double-tap zoom, swipe, rotate, mirror, filmstrip, touch lock, slideshow with effects, details with EXIF and histogram, editor (crop, rotate, flip, adjust, filters; always saves a copy).

**Video player:** swipe gestures, double-tap skip, speed, aspect, repeat, A-B loop, track choice, subtitle file, frame step and save, sleep timer, screen lock, optional picture in picture.

**Tools:** two-folder File panels, duplicate and similar photo finder, storage overview, large files, recently viewed (off by default).

**Privacy:** PIN lock, inactivity lock, screenshot blocking, private vault, decoy gallery, history off by default.

**Looks:** 8 animated themes, light/dark/follow phone, accent colours, animation strength, 4 layouts (Classic, Floating, Explorer, Cinema).

# Known limitations

- Android 11 or newer only.
- No tags, face or object search, map view, cloud sync or backup.
- Folders can only be renamed in File panels, which needs All files access.
- Without All files access, Android asks for confirmation (per 2,000 files) and moves are limited to the media folders.
- **Speed with very many files:** moving a whole folder within one drive in File panels is a single rename and near-instant. Moving or trashing files selected one by one takes a few milliseconds each on the test emulator, so 100,000 files would take several minutes. Copying, and moving between phone and SD card, depend on how much data there is.
- 100,000 real files have not been tested on a phone.
- If the phone switches off during a copy between drives, the source is kept, but a `.aurora-part-…` file may be left in the destination.
- Some video formats depend on your phone's hardware.
- Removing location when sharing works for JPEG, PNG and WebP only.
- The vault cannot open pictures over 100 MB; restore them first.
