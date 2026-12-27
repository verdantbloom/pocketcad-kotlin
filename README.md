# pocketcad-kotlin

Parametric CAD (FreeCAD-style): Kotlin for Android. Part of [pocketcad](https://github.com/verdantbloom/pocketcad).

Status: milestone M0. The app opens a pocketcad document or a bundled sample, computes the solid, shows it in 3D
and exports a binary STL. Editing comes with M1.

- One finger orbits, two fingers pan and zoom, a double tap fits the part to the screen.
- Files are opened and saved through the system file picker. The app has no storage permission. It uses the
  internet only for [feedback](#feedback) that you send yourself.
- A broken file gives a message naming the feature; the last good part stays on screen, greyed out.

## Feedback

**Samples > Feedback** opens a form. Nothing is sent before you tap Send. The message, and the picture if it
stays ticked, become a public issue in this repository.

- Sent: your words, the chosen button, the app and Android versions, the phone model, the screen size, a few counts
  (such as triangles) and the error on screen, with names replaced by "…".
- The picture shows only this app's window, with the model as you see it, taken before the form opens. Names and
  messages are painted over.
- Not sent: the document itself, file names, or anything that identifies the device.
- Without a connection the report waits in the app's private storage, which is left out of backups, and goes when the
  app is next opened. At most 10 reports or 4 MB wait; beyond that the oldest pictures are dropped, then the oldest
  reports.
- Reports go to `https://cad.verdantbloom.bar/api/feedback` over HTTPS; unencrypted traffic is blocked. The
  tests use a server of their own.

## Build

You need:

- A full JDK, 17 or newer (built with 21). Set `JAVA_HOME` to it; a runtime without `javac` is not enough.
- The Android SDK, with `ANDROID_HOME` set (or `sdk.dir` in an untracked `local.properties`), and:
  `sdkmanager "platforms;android-37.2" "build-tools;36.0.0" "ndk;30.0.16248370" "cmake;4.1.2"`
- A C++17 compiler for the host tests, and `git`. The first build fetches
  [Manifold](https://github.com/elalish/manifold) v4.0.0 and checks its commit.

```
./gradlew :app:assembleDebug
```

The APK is `app/build/outputs/apk/debug/app-debug.apk`, for arm64 phones with Android 10 or newer. Add
`-Ppocketcad.abis=x86_64` to build for an emulator instead.

## Test

The conformance tests need the
[shared fixtures](https://github.com/verdantbloom/pocketcad/tree/main/fixtures/cad). They are found by themselves
when this repository is checked out inside pocketcad. Otherwise set `POCKETCAD_FIXTURES` to the `fixtures/cad` folder.

```
./gradlew test                            # on this machine, with Manifold built for it
./gradlew :app:connectedDebugAndroidTest  # on a connected phone or emulator
```

Both run every shared fixture and those in `fixtures-local/`. The device tests also check drawing, the screen
itself and the feedback form; the screen tests are skipped while the phone is locked. Gradle removes the app from the
phone after the device tests, so install it again afterwards.

To evaluate a document or read back an exported STL without a phone:

```
./gradlew -q :conformance:tool --args="eval part.pcad part.stl"
./gradlew -q :conformance:tool --args="stl part.stl"
```

## Install

With USB debugging on:

```
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Layout

| Folder | Contents |
|---|---|
| `core` | Document model, validation, tessellation, evaluation, STL, camera maths. Plain Kotlin, no Android |
| `native` | The JNI layer and the script that fetches Manifold |
| `kernel-jni` | The Kotlin side of the kernel, and its build for this machine |
| `kernel-android` | The same native code built for phones |
| `conformance` | The fixture runner used by host and device tests, and the command line tool |
| `feedback` | Feedback reports: contents, sending and the queue. Plain Kotlin, no Android |
| `render` | OpenGL ES 3 view and touch controls |
| `app` | The Android app and its samples |
| `fixtures-local` | Extra fixtures; expected values come from the formulae in `make_fixtures.py` |

## Documents

- [SPEC.md](SPEC.md): what gets built, milestone by milestone
- [RESEARCH.md](RESEARCH.md): sources, and what was not verified
- [Shared file format](https://github.com/verdantbloom/pocketcad/blob/main/SPEC.md), which overrides this repo's SPEC.md where they differ
- SHARED.md: this track's original format proposal, superseded

## Licence

0BSD. Third-party dependencies keep their own licences; see [THIRD-PARTY.md](THIRD-PARTY.md).
