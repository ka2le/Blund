<p align="center">

## Android 0.1.3

Use the sleep timer with compatible listening apps, including Buds and Readwings. The library distinguishes similar series names and includes updated playback and timer controls.

[Download the latest release](https://github.com/ka2le/Blund/releases/latest)

### Earlier release — 8 December 2026

Timed sleep expiry rewinds playback by two minutes (bounded at the file start), while natural file/section endings retain their boundary. See [verified 0.1.1 source and APK notes](RELEASE-2026-12-08.md).
  <img src="design/blund-icon.png" alt="Blund's closed-eye icon" width="112" />
</p>

# Blund

**Your audiobooks. Your bedtime.**

An offline Android MP3 player for falling asleep to audiobooks, podcasts, and familiar stories. Pick a folder, settle into listening, and let the sleep timer pause the audio quietly.

**[Download Blund.apk](https://github.com/ka2le/Blund/releases/latest/download/Blund.apk)** · [All releases](https://github.com/ka2le/Blund/releases)

Requires **Android 9 or newer**. The download is a signed development APK for direct installation.

## Made for listening in bed

- **A library of your own files.** Add a folder for each book or show. MP3s in its subfolders become one playlist, with natural chapter and episode ordering.
- **Pick up where you left off.** Each book remembers its file and position. Drag books or episodes into your preferred order without moving the original files.
- **Sleep timers that fit the story.** Stop after listening minutes, a number of files, whichever comes first or last, or the end of a season/CD. Timed stops fade out over eight seconds.
- **A quiet next session.** Timer expiry pauses playback and silently restores the saved preset, ready for the next time you press Play.
- **Fine control at low volume.** Quiet output makes the phone's volume range gentler. Optional loudness leveling brings soft speech and louder passages closer together.
- **Controls within reach.** A portrait player, a large play/pause button, quick timer extensions, and a notification that puts the sleep timer first.
- **Personal night shortcuts.** Configure motion actions, including face-down Pause and face-up Resume, with optional night hours.
- **Your own atmosphere.** Choose separate player and episode-list artwork for each book or show.

No account or streaming service is needed. The app has no Internet permission; your audio stays on your device.

## Install

1. Open **[Download Blund.apk](https://github.com/ka2le/Blund/releases/latest/download/Blund.apk)** on your Android phone.
2. Open the downloaded file. If Android asks, allow your browser or file manager to install unknown apps.
3. Install Blund, open it, and select a folder containing your MP3s.
4. Choose a book or show, set a sleep timer, and press Play.

To update, install a newer APK over the existing app. The published APK uses the existing package ID (`dev.kalle.bedtime`) and persistent signing key, preserving the library, saved positions, and settings. Uninstalling clears that data, and Android backup is disabled.

Folder access uses Android's folder picker. Notifications support background and lock-screen playback. The optional dim-screen shortcut asks for permission to modify system brightness when first used.

## How the timer works

Timer minutes count **listening time**: pauses and buffering do not count. A file counts when it ends naturally; manually skipping it does not use up a file allowance.

Saving only sound settings keeps the current countdown. Quick extensions affect the current session, while saved presets remain unchanged. After expiry, the app pauses and restores the full saved preset without a message. Press Play to continue from the saved position or the next file at a file boundary.

Motion Resume only follows a motion pause; it cannot undo a manual pause or sleep-timer expiry. Background notification persistence and motion behavior depend on the phone's Android and battery settings.

## Build from source

Blund uses Kotlin, Jetpack Compose, and Media3, with Gradle 8.13, Android Gradle Plugin 8.13.2, and Kotlin 2.2.21.

### Windows

Install **JDK 21** and an **Android SDK** with Platform 36 and Build-Tools 35.0.0. Set `JAVA_HOME` to the JDK, and create an untracked `local.properties` containing your SDK path, for example:

```properties
sdk.dir=C:/Android/Sdk
```

Then run:

```powershell
git clone https://github.com/ka2le/Blund.git
cd Blund
# Create local.properties here with your Android SDK path.
.\build.ps1
```

The script runs unit tests and Android lint, then builds **`dist/Blund.apk`**. It also refreshes `dist/BedtimePlayer.apk` for older local shortcuts. Use `./build.ps1 -SkipChecks` for subsequent quick builds.

If the original local toolchain exists under `.tools`, the script uses its JDK automatically. Android Studio can also open the project; select JDK 21 as the Gradle JDK.

The build script creates `.signing/debug.keystore` on a fresh checkout. Keep your key for future updates. A fresh checkout's new key cannot update the published APK; official downloads continue to use the original private key. Signing keys, SDK paths, local tools, and generated APKs are excluded from Git.

With a phone connected through Android debugging, install the built APK using:

```powershell
.\install.ps1
# If more than one device is connected:
.\install.ps1 -Device SERIAL
```

`install.ps1` expects ADB at `.tools/android-sdk/platform-tools/adb.exe`. With another SDK location, use Android Studio's Run button or `adb install -r dist/Blund.apk`.

### Other platforms

Use the same JDK and SDK versions, create a private development key, then invoke the Gradle wrapper:

```sh
mkdir -p .signing
keytool -genkeypair -keystore .signing/debug.keystore \
  -storepass android -alias androiddebugkey -keypass android \
  -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Blund Development"
sh ./gradlew testDebugUnitTest lintDebug assembleDebug
```

Gradle writes `app/build/outputs/apk/debug/app-debug.apk`.

## Project notes

- [`app/src/main`](app/src/main) — player, library, audio processing, motion controls, and Android resources.
- [`app/src/test`](app/src/test) — local unit tests for timers, ordering, audio processing, motion, and recovery.
- [`app/src/androidTest`](app/src/androidTest) — device and emulator playback/workflow checks.
- [`design`](design) — the Blund icon, source artwork, and earlier explorations.
- [Implementation notes](docs/implementation-notes.md) — detailed behavior and historical verification records.

Unit tests and lint run as part of the standard build. Device/emulator checks are separate; hardware motion behavior and manufacturer-specific notification presentation still need physical-device verification.

## Latest update — 3 December 2026

Protected library recovery, retained browsing position, complete removal Undo, accurate motion availability and inline series renaming.

[Download the latest APK](https://github.com/ka2le/Blund/releases/latest/download/Blund.apk) · [Changes and verification](docs/RELEASE-2026-12-03.md)
