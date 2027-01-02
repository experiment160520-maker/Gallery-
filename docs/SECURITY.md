# Security, privacy and permissions

## Three different things

| | Encrypted? | Protects against |
|---|---|---|
| Ordinary photos (and hidden albums) | **No** | Only someone using this app without your PIN |
| Private vault | **Yes**, AES-256-GCM | Other apps and file managers reading those files |
| Decoy gallery | No | Someone you hand the phone to and give the decoy PIN |

## App PIN
- PINs are never stored or logged. A salted PBKDF2-HMAC-SHA256 result (120,000 rounds) is stored, mixed with a key held in Android Keystore.
- After 4 wrong tries there are delays: 30 s, 1 min, 5 min, 15 min, then 1 hour. Nothing is ever wiped.
- Only the main PIN resets the counter.
- So the lock screen can open on the last digit, the app stores **how many digits** each PIN has (not the digits). Someone who can read the app's private data would learn the length. The decoy PIN must be the same length as the main PIN.
- A 26-character recovery code resets a forgotten main PIN. Anyone who has it can do the same, so keep it private.
- A short PIN is weak against someone with full control of the phone. Use 6 digits or more.

## Decoy gallery
- The decoy profile reads only the folders (including subfolders) that you pick in Android's folder picker. It does not query the phone's media library.
- It is read-only, has its own settings and favourites, and has no vault, Trash or dual gallery.
- It is **not** forensic deniability. Someone who inspects the phone can find your files, and can see that this app requested photo access.
- Do not choose a folder that contains anything private.
- Setting up the decoy switches fingerprint unlock off. You can switch it back on, but **your fingerprint always opens the real gallery**, so someone who can make you touch the sensor gets past the decoy.

## Private vault
- Each file has its own random key, wrapped by a master key. The master key needs your PIN or recovery code, and is also sealed by Android Keystore.
- An import is decrypted and compared before it counts as done. Originals stay unless you choose to move them to Trash.
- Moving an original to Trash does not erase it. It stays readable until the Trash is emptied, and flash storage cannot promise old data is unrecoverable.
- Restored copies are ordinary unencrypted files in `Pictures/Restored` or `Movies/Restored`.
- **Uninstalling the app or clearing its data destroys the vault.** It is not backed up.

## Your files
- A file move or copy never overwrites; a clash becomes `name (1)`.
- A move between storage drives in direct mode copies, compares SHA-256, then removes the source.
- Deleting means moving to Trash. In direct mode the Trash is a `.AuroraTrash` folder on the same drive and is never emptied automatically. Without All files access, Android's own Trash is used and Android empties it after about 30 days.
- Wrong PINs never delete anything.
- A file job can be stopped. Items already processed stay processed.

## Permissions
| Permission | Why |
|---|---|
| Photos and videos | To show your library |
| Media location | So copies and vault imports keep their location data, and to show location if you turn that on |
| All files access (optional) | Instant moves, restorable Trash, the dual gallery's Folder view. **The app can then read and change every file in shared storage.** |
| Notifications, foreground service, wake lock | To finish long file jobs; the notification shows no file names |
| Biometric / fingerprint | Optional unlock |
| Set wallpaper | "Set as" wallpaper |

There is no internet permission. The build fails if one appears. Sharing hands the file to the app you pick, which may use the internet.

## Newer features

- **Locked albums** are left out of the library, search and tools until you enter the main PIN, and lock again when the app leaves the screen. This is not encryption.
- **Open with** is a separate screen that receives one item from another app and never loads your library. It does not ask for the PIN, because the other app already has that item.
- **Text search** runs Tesseract on the phone. The words are stored encrypted in the app's private storage (key wrapped by Android Keystore), only for the main gallery. "Delete text index" removes them. Vault items are never read. The library is downloaded from JitPack when the app is built; the language file is the `eng.traineddata` from the tesseract-ocr `tessdata_fast` project (SHA-256 `7d4322bd2a7749724879683fc3912cb542f19906c83bcc1a52132556427170b2`).
- **Widget:** the app keeps a small copy of the chosen photo. Remove it under Privacy dashboard.

## Other limits
- No app can protect you from spyware, a rooted or compromised phone, or someone who knows your PIN.
- Android and other gallery apps may keep their own thumbnails of ordinary photos.
- Picture in picture is on by default. A popped-out video stays visible over other apps, outside the app lock. Switch it off in Settings if that matters.
- Fingerprint unlock accepts any fingerprint enrolled on the phone.
- The code has not had an independent security audit.
