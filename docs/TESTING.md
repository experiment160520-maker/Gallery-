# Test results

Run by GitHub Actions on 31 December 2026, commit `5aa4599`, run 10.

| Check | Result |
|---|---|
| Unit tests (PIN 6, media 6, vault encryption 4, file operations 9) | 25 of 25 passed |
| Tests on an Android 15 (API 35) emulator | 9 of 9 passed |
| Release APK installs and starts on the emulator | Passed |
| Release APK has no internet permission | Passed |
| Android lint | 0 errors, 54 warnings |

The emulator tests cover: two PINs opening two profiles, lockout counting, recovery, vault import/verify/restore/delete, moving, copying, trashing and restoring 3,000 files, loading 2,000 items, and a tap-through of first start, multi-select, viewer, video player, file panels, decoy setup with the real folder picker, decoy isolation, wrong PIN, vault import, the other themes and layouts.

## Emulator timings (3,000 small files; a real phone will differ)
| Job | Time |
|---|---|
| Move | 10 s |
| Copy | 29 s |
| Move to Trash | 9 s |
| Restore | 10 s |

## Not tested
A physical phone; fingerprint; SD card or USB drive; 100,000-file libraries; running out of space or power loss during a job; the Android confirmation dialogs used without All files access; picture in picture; wallpaper; phone makers' custom Android versions; Android 11 to 14 and 16 or newer.
