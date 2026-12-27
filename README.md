# pocketcad-kotlin

Parametric CAD (FreeCAD-style): Kotlin for Android. Part of [pocketcad](https://github.com/verdantbloom/pocketcad).

Status: milestone M1, except edge lines, standard views and selecting by tapping the solid, and from M2 sketches with
constraints, pad and pocket, and from M4 rounded and bevelled corners and outlines. The app makes and edits pocketcad documents (format versions 1 and 2), shows the solid in
3D while you type, and exports a binary STL. Not there yet: revolve, sketches on a face, trim, splines,
expressions and STEP.

- **Add** offers every feature of the format: box, cylinder, sphere, extrude, move / turn, union, subtract and
  intersect. A new part starts with a box, because the format has no empty document.
- Tap a feature to change its numbers, its outline or the solids it uses. ⋮ renames, moves or deletes it, or makes it
  the result. A feature can only use earlier ones, and one that is in use cannot be deleted; the app says so.
- **Add > Sketch** opens a drawing on the XY, XZ or YZ plane, at an offset if you like. See [Sketches](#sketches).
- Undo and Redo go back up to 200 steps. Typing one number is one step.
- The work in progress is kept on the phone and comes back when the app was closed or ended. **Save** writes a
  `.pcad` file; the app asks before unsaved changes are dropped. Anything in a file that this version does not know
  stays in it.
- One finger orbits, two fingers pan and zoom, a double tap fits the part to the screen.
- Files are opened and saved through the system file picker. The app has no storage permission. It uses the
  internet only for [feedback](#feedback) that you send yourself.
- An error is shown at the feature that causes it; the last good part stays on screen, greyed out.

## Sketches

- Draw lines in a chain, rectangles, circles, arcs and points. Tap for a place on the grid or an old point. For an exact
  place, hold and slide: a cross stays above the finger, with an enlarged view and the coordinates.
- Two fingers move and zoom. With **Select**, drag a point, line or circle; what is constrained stays constrained.
- Select one or more things to see the constraints that fit them. All 17 types of the format are there. Sizes are typed
  as numbers, or only measured.
- The app shows how many degrees of freedom are left, which constraints repeat others, and which ones are in the way of
  a change that is impossible. An impossible change is not made. This is written below the drawing, never over it.
- **Fit** leaves room for the dimensions as well, and texts are placed so that they do not cover each other.
- **Done** asks what the sketch becomes: a pad, a pad joined to the result, or a pocket cut out of it. A pocket is a pad
  and a subtract in the file. Changing the sketch later rebuilds the solid.
- A document without sketches is still written as version 1.

## Rounded and bevelled edges

- **In a sketch:** select two lines, or the point where they meet, then **Round corner** or **Bevel corner**. The size
  can be changed at the new arc or line. Sizes that were measured to the corner are still measured to the sharp corner.
- **On a solid:** **Add > Round edges** or **Bevel edges**, then tap an edge in the 3D view or choose it from the list:
  top, bottom, the opening or floor of a pocket, the foot of a boss. All of the outline is taken; the step can be
  limited to some outlines or single sides.
- It works on the outlines of boxes, cylinders, extrusions and pads. For a pocket or boss, the app puts the step on its
  pad, before the cut or join. Edges of spheres, and edges that only come about where solids meet, cannot be rounded;
  the app says why. For an upright edge, round the corner in the sketch.
- A size that does not fit is a fault at that step, and the last good part stays on screen. So is an edge that is no
  longer in the sketch; it can be taken out of the step.

## Feedback

**Menu > Feedback** opens a form. Nothing is sent before you tap Send. The message, and the picture if it
stays ticked, become a public issue in this repository.

- Sent: your words, the chosen button, the app and Android versions, the phone model, the screen size, a few counts
  (triangles, features and, in a sketch, its tool, entities, constraints and degrees of freedom), whether a feature is being edited, and the error on screen, with names replaced by "…".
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
[shared fixtures](https://github.com/verdantbloom/pocketcad/tree/main/fixtures): `cad`, `cad-v2`,
`cad-v2-solve`, `cad-v2-rims` and `cad-v2-corners`. They are found by themselves when this repository is checked out
inside pocketcad. Otherwise set `POCKETCAD_FIXTURES` to the `fixtures/cad` folder, with the others beside it.

```
./gradlew test                            # on this machine, with Manifold built for it
./gradlew :app:connectedDebugAndroidTest  # on a connected phone or emulator
```

Both run every shared fixture and those in `fixtures-local/`. The device tests also check drawing, the editor, sketching, rounding
and the feedback form; the screen tests are skipped while the phone is locked. Gradle removes the app from the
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
| `core` | Document model, editing, undo, validation, sketch solver, profiles, rounds and bevels, tessellation, evaluation, STL, camera maths. Plain Kotlin, no Android |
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
