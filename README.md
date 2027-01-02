# Aurora Gallery

A private, offline photo and video gallery for Android 11 and newer.

- No internet permission, so the app itself cannot upload anything. No ads, accounts or analytics.
- App PIN, encrypted private vault, and an optional **decoy PIN** that shows only the folders you choose.
- 14 animated themes, 4 layouts, many ways to multi-select, and a dual gallery (two galleries on one screen).
- A photo viewer with zoom, filmstrip, slideshow and editor, and a video player with gestures, speed, A-B loop, picture in picture and more.

## Install it using only your phone

1. Open this repository in your phone's browser (not the GitHub app) and **sign in**.
2. Tap **Actions**, then the newest **Build and test** run that has a file at the bottom. A green tick means every test passed. Do not install from a run with a red cross.
3. Scroll to **Artifacts** and tap **AuroraGallery-APK**. A `.zip` file downloads. (GitHub deletes these after 90 days; use **Run workflow** or ask for a new build if none is left.)
4. Open your **Files** app, go to **Downloads**, tap the zip and choose **Extract**.
5. Tap **AuroraGallery.apk**. If Android asks, allow your Files app to **install unknown apps**, then go back and tap **Install**. You can switch that permission off again afterwards.

**Before you put anything in the private vault, do the signing key step below.** Without it, the next version cannot be installed over this one, and uninstalling destroys the vault.

## Set up your signing key (once)

The signing key proves that an update comes from you. It must stay secret.

1. In the repository, tap **Settings → Secrets and variables → Actions → New repository secret**. If you cannot see Settings, turn on your browser's "Desktop site".
2. Name `SIGNING_KEYSTORE_B64`, value: the long text from your key file. Save.
3. Add another secret named `SIGNING_PASSWORD` with your password. Save.
4. Go to **Actions**, open the latest run and tap **Re-run all jobs**. Install the APK from that run.

Keep the key and password somewhere safe. Never add them to the repository's files. To create your own key on a computer:

```
keytool -genkeypair -storetype PKCS12 -keystore aurora.p12 -alias aurora -keyalg RSA -keysize 3072 -validity 10000
base64 -w0 aurora.p12
```

## First start

1. Allow access to photos and videos.
2. Create a PIN and **write the recovery code on paper**. It is shown once.
3. Optional: **More → Settings → Security → All files access**. This makes moves instant and turns on the restorable Trash and the dual gallery's Folder view. It is a powerful permission; read [Security](docs/SECURITY.md) first.
4. Try file actions on a few unimportant copies before using them on important files, and keep a backup somewhere else. No app can replace a backup.

## Updating

Install the new APK on top of the old one. **Do not uninstall** if you use the vault. This works only with your own signing key.

## Privacy of this repository

This repository is **public**: anyone can read the code and see build logs. It contains none of your photos or PINs. You can make it private under **Settings → General → Change repository visibility** (private repositories have a monthly limit of free build minutes).

## More

- [Features and known limitations](docs/FEATURES.md)
- [Security, privacy and permissions](docs/SECURITY.md)
- [How it is built](docs/ARCHITECTURE.md)
- [Test results](docs/TESTING.md)
