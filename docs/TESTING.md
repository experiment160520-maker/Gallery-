# Test results

Run by GitHub Actions on 2 January 2027 (UTC), commit `1614f13`, run 29.

| Check | Result |
|---|---|
| Unit tests (PIN 6, media 6, vault encryption 4, file operations and others) | 27 of 27 passed |
| Tests on an Android 15 (API 35) emulator | 16 of 16 passed |
| Release APK installs and starts on the emulator | Passed |
| Release APK has no internet permission | Passed |
| Android lint | 0 errors, 82 warnings |

The emulator tests cover: two PINs opening two profiles, lockout counting, recovery, vault import/verify/restore/delete, moving, copying, trashing and restoring 3,000 files, loading 2,000 items, thumbnail sharpness, and a tap-through of first start, multi-select, viewer, video player and its menu, copying 12 photos in the dual gallery, decoy setup with two folders in the real folder picker, auto-unlock, decoy isolation, wrong PIN, vault import, the other themes and layouts. New in run 29: reading text in a picture and storing it encrypted, decoding a saved GIF, a locked album staying out of the library until unlocked, opening a photo the way another app would, switching the home screen icon, and the small widget copy.

## Emulator timings (3,000 small files; a real phone will differ)
| Job | Time |
|---|---|
| Move | 5 s |
| Copy | 17 s |
| Move to Trash | 5 s |
| Restore | 5 s |

## Not tested
A physical phone; fingerprint; SD card or USB drive; 100,000-file libraries; running out of space or power loss during a job; the Android confirmation dialogs used without All files access; picture in picture; wallpaper; the hold-to-speed marker; most new viewer and video menu entries; the dual gallery Move button; tags, batch rename, album groups, drawing, collage, GIF maker and the screens around album locking (their underlying code is only partly covered above); motion photos, panoramas and 360° with real files; placing the widget on a home screen; text search in the installed release build; phone makers' custom Android versions; Android 11 to 14 and 16 or newer.
