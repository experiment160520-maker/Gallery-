# Test results

Run by GitHub Actions on 2 January 2027 (UTC), commit `018eaad`, run 22.

| Check | Result |
|---|---|
| Unit tests (PIN 6, media 6, vault encryption 4, file operations 9) | 25 of 25 passed |
| Tests on an Android 15 (API 35) emulator | 10 of 10 passed |
| Release APK installs and starts on the emulator | Passed |
| Release APK has no internet permission | Passed |
| Android lint | 0 errors, 60 warnings |

The emulator tests cover: two PINs opening two profiles, lockout counting, recovery, vault import/verify/restore/delete, moving, copying, trashing and restoring 3,000 files, loading 2,000 items, thumbnail sharpness, and a tap-through of first start, multi-select, viewer, video player and its menu, copying 12 photos in the dual gallery, decoy setup with two folders in the real folder picker, auto-unlock, decoy isolation, wrong PIN, vault import, the other themes and layouts.

## Emulator timings (3,000 small files; a real phone will differ)
| Job | Time |
|---|---|
| Move | 9 s |
| Copy | 30 s |
| Move to Trash | 9 s |
| Restore | 10 s |

## Not tested
A physical phone; fingerprint; SD card or USB drive; 100,000-file libraries; running out of space or power loss during a job; the Android confirmation dialogs used without All files access; picture in picture; wallpaper; the hold-to-speed marker; most new viewer and video menu entries; the dual gallery Move button; phone makers' custom Android versions; Android 11 to 14 and 16 or newer.
