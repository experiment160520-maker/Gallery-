# How it is built

Kotlin, Jetpack Compose and Material 3. One app module.

| Folder | Contents |
|---|---|
| `core/` | Plain Kotlin with unit tests: PIN rules, vault encryption, file operations, search, sort, selection |
| `security/` | PIN storage, recovery and Keystore |
| `data/` | Media loading, per-profile sessions, background file jobs, vault storage |
| `ui/` | Screens, themes and layouts |

**Profiles:** a PIN check creates a `Session` with its own media source, settings and image cache. Locking destroys it. The primary session reads Android's MediaStore; the decoy session can only walk the chosen folders.

**No database:** MediaStore already indexes media, so a second copy of your file list is not stored. Small settings use SharedPreferences; each vault item has an encrypted metadata file.

**Updating or changing the app:** every push to GitHub builds and tests it (`.github/workflows/build.yml`). Versions of libraries are in `app/build.gradle.kts` and `build.gradle.kts`. The version number is the build run number. Ask for changes, wait for a green tick, then install the new APK over the old one.

**Building on a computer:** install JDK 21 and the Android SDK, then run `./gradlew testDebugUnitTest assembleRelease`.
