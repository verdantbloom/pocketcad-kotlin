# cad-kotlin: research findings

Date: 2026-12-26. Five research subagents ran in parallel (FreeCAD inventory; kernels; rendering and
input; prior art, licences, formats, testing; build recipe and solver libraries). The track lead then
re-checked the claims the design rests on against primary sources.

Status tags used below:

- **[V-lead]** checked by the track lead today, from the primary source or a command on this machine.
- **[V-sub]** reported by a subagent from a page it fetched; not re-checked by the lead.
- **[U]** unverified: from background knowledge, or the fetch failed. Treat as a lead, not a fact.

No builds were run and the phone was not touched, so everything about "this compiles" or "this runs
on the Pixel" is untested by definition. Those items are collected in section 9.

## 1. Local machine

| Item | Value | Status |
|---|---|---|
| System Gradle | 9.8.1 (embedded Kotlin 2.4.10), launcher JVM 25.0.5.1 | [V-lead] `gradle --version` |
| JDK | OpenJDK 25.0.5.1 (four-part version string) | [V-lead] `java -version` |
| Other JDKs in `~/.jdks` | 17.0.21.1, 21.0.12.1, 27, GraalVM 25.3.4.1 | [V-sub] |
| Gradle wrapper dists already cached | 8.10.2, 8.13, **9.8.1** | [V-lead] `ls ~/.gradle/wrapper/dists` |
| `~/.gradle` | 2.9 GB, on `/` which is 95% full (16 GB free) | [V-lead] |
| SDK platforms | android-35, android-36, android-37.0 (`ApiLevel=37.0`), android-37.2 (`ApiLevel=37.2`) | [V-lead] / [V-sub] |
| Build tools | 35.0.0, 36.0.0, 37.0.0 | [V-sub] |
| NDK | 30.0.16248370 (r30) only; `meta/platforms.json` min API 21, max 37 | [V-lead] / [V-sub] |
| SDK CMake | 4.1.2, **with bundled `ninja` 1.12.1** | [V-lead] |
| System CMake | 4.4.5; `ninja` is not on PATH; `g++` 15.2.0 and `make` are present | [V-lead] |
| Rust | 1.100.1; installed targets: wasm32-unknown-unknown, x86_64 linux gnu and musl. No Android target | [V-lead] `rustup target list --installed` |
| Host | 16 cores, 61 GB RAM | [V-lead] |

## 2. Build toolchain versions

| Item | Latest stable | Source | Status |
|---|---|---|---|
| Android Gradle Plugin | 9.5.3 (9.6.0-rc01 and 9.7.0-alpha01 exist) | https://dl.google.com/dl/android/maven2/com/android/tools/build/gradle/maven-metadata.xml | [V-lead] |
| Gradle | 9.9.4, built 2026-12-10 | https://services.gradle.org/versions/current | [V-lead] |
| Kotlin Gradle plugin | 2.5.0 (2.5.20-Beta1 exists) | https://repo1.maven.org/maven2/org/jetbrains/kotlin/kotlin-gradle-plugin/maven-metadata.xml | [V-lead] |
| Compose compiler plugin | same version as Kotlin (2.5.0) | Maven metadata of `org.jetbrains.kotlin.plugin.compose` | [V-sub] |
| Compose BOM | 2026.12.00 | https://dl.google.com/dl/android/maven2/androidx/compose/compose-bom/maven-metadata.xml | [V-lead] |
| androidx.activity:activity-compose | 1.13.1 | Google Maven metadata | [V-lead] |
| androidx.lifecycle (viewmodel-compose) | 2.11.1 | Google Maven metadata | [V-lead] |
| androidx.core:core-ktx | 1.20.0 | Google Maven metadata | [V-lead] |
| kotlinx-serialization-json | 1.13.0, Apache-2.0 | Maven Central metadata; repo LICENSE.txt | [V-lead] |
| kotlinx-coroutines (core, android) | 1.11.0 stable (1.12.0-rc01 exists) | Maven Central metadata | [V-lead] |
| JUnit 4 | 4.13.2 | Maven Central metadata | [V-lead] |
| JUnit Jupiter | 6.1.3 stable (6.2.0-M1 exists) | Maven Central metadata | [V-lead] |
| Kotest property | 6.3.0; project is Apache-2.0 | Maven Central metadata; https://github.com/kotest/kotest | [V-lead] version, [V-sub] licence |
| androidx.test runner / ext:junit | 1.7.0 / 1.3.0 | Google Maven metadata | [V-lead] |
| androidx.benchmark | 1.5.0 | Google Maven metadata | [V-lead] |
| EJML (ejml-ddense) | 0.46.1, Apache-2.0 (POM) | Maven Central | [V-lead] |

AGP 9.5 compatibility table, from https://developer.android.com/build/releases/agp-9-5-0-release-notes
[V-lead]: maximum API level 37; Gradle minimum and default 9.6.0; SDK Build Tools 36.0.0; default NDK
28.2.13676358; JDK minimum and default 17. The fixed-issue list for 9.5.0 includes "Warning in
generateReleaseRFile task when using JDK 25", which shows JDK 25 is exercised, but the notes do not
state JDK 25 as supported.

Other build facts:

- Gradle runs on JVM 25 from Gradle 9.1.0; JVM 17 to 27 supported.
  https://docs.gradle.org/current/userguide/compatibility.html [V-sub]. System Gradle 9.8.1 starts on
  JDK 25.0.5.1 here [V-lead].
- AGP 9.6 release notes: Gradle minimum 9.9.3, build tools 37.0.0, KGP minimum 2.2.10 and default
  2.5.0. https://developer.android.com/build/releases/agp-9-6-0-release-notes [V-sub]. The default KGP
  of AGP 9.5 was not read [U].
- AGP 9 has built-in Kotlin: do not apply `org.jetbrains.kotlin.android`; still apply the compose and
  serialization Kotlin plugins. https://developer.android.com/build/migrate-to-built-in-kotlin [V-sub]
- compileSdk with a minor level uses `compileSdk { version = release(N) { minorApiLevel = M } }`.
  https://developer.android.com/reference/tools/gradle-api/9.0/com/android/build/api/dsl/CompileSdkSpec
  [V-sub]. Whether AGP 9.5.3 resolves `release(37)` to the local `android-37.0` directory is [U].
- NDK r30: LLVM clang-r574158c, max API 37 for sysroots.
  https://github.com/android/ndk/wiki/Changelog-r30 [V-lead]
- 16 KiB pages: "The 16 KiB page size compatibility option that was added in r27 is now on by default"
  (NDK r28 changelog, https://github.com/android/ndk/wiki/Changelog-r28) [V-lead]. Apps targeting
  API 35+ must support 16 KB pages on 64-bit devices.
  https://developer.android.com/guide/practices/page-sizes [V-sub]
- The four-part JDK version string broke older Kotlin plugins and Gradle 8.x (local skill
  `jvm-project-bootstrap`). Whether KGP 2.5.0 and AGP 9.5.3 parse it is [U]; JDK 17 and 21 are
  installed as a fallback toolchain.
- KMP: `com.android.kotlin.multiplatform.library` is the supported Android target plugin for KMP
  libraries; it cannot do native builds. https://developer.android.com/kotlin/multiplatform/plugin
  [V-sub]
- JNI: native threads need `AttachCurrentThread`; class refs need `NewGlobalRef`.
  https://developer.android.com/ndk/guides/jni-tips [V-sub]. Direct ByteBuffer and
  `GetPrimitiveArrayCritical` practice, and the absence of the Java FFM API on ART: [U].
- kotlinx.serialization `classDiscriminator`, `ignoreUnknownKeys`, `JsonTransformingSerializer`,
  `JsonContentPolymorphicSerializer`: the docs fetch failed, so the exact behaviour is [U]. The spec
  avoids depending on it by parsing features through `JsonObject` by hand.

## 3. Geometry kernels

### Manifold (chosen)

All [V-lead] unless tagged, read from tag `v4.0.0` on raw.githubusercontent.com.

- Licence Apache-2.0. https://raw.githubusercontent.com/elalish/manifold/master/LICENSE
- Latest tag v4.0.0 (`git ls-remote --tags`; `CMakeLists.txt` sets 4.0.0). Subagent read a publish
  date of 2026-12-09 from the GitHub releases API [V-sub].
- CMake minimum 3.18, C++17 by default.
- "Manifold no longer has **any** required dependencies" (README). The v4.0.0 source list has its own
  `boolean2*.cpp`, `cross_section.cpp`, `minkowski.cpp`, `quickhull.cpp`; no Clipper2 reference was
  found in the README, `manifoldDeps.cmake` or `src/CMakeLists.txt`. So the Clipper2 (BSL-1.0)
  dependency of older Manifold versions does not apply at this tag.
- CMake options and defaults: `MANIFOLD_PAR` OFF, `MANIFOLD_TEST` ON, `MANIFOLD_CBIND` ON,
  `MANIFOLD_PYBIND` OFF, `BUILD_SHARED_LIBS` ON, `MANIFOLD_FUZZ` OFF, `TRACY_ENABLE` OFF,
  `ASSIMP_ENABLE` OFF, `MANIFOLD_USE_BUILTIN_TBB` OFF (fetches oneTBB v2022.3.0 only if enabled).
  The README also documents `MANIFOLD_DOWNLOADS=OFF` for offline builds.
- C API header `bindings/c/include/manifold/manifoldc.h` (602 lines) contains, among others:
  `manifold_of_meshgl64`, `manifold_get_meshgl64`, `manifold_union`, `manifold_difference`,
  `manifold_intersection`, `manifold_batch_boolean`, `manifold_extrude(polygons, height, slices,
  twist_degrees, scale_x, scale_y)`, `manifold_revolve(polygons, quality, revolve_degrees)`,
  `manifold_sphere`, `manifold_cylinder`, `manifold_cube`, `manifold_hull`, `manifold_minkowski_sum`,
  `manifold_minkowski_difference`, `manifold_level_set`, `manifold_smooth_by_normals`,
  `manifold_refine*`, `manifold_simplify`, `manifold_slice`, `manifold_project`,
  `manifold_split_by_plane`, `manifold_trim_by_plane`, `manifold_mirror`, `manifold_transform`,
  `manifold_ray_cast`, `manifold_volume`, `manifold_surface_area`, `manifold_genus`,
  `manifold_status`, `manifold_original_id`, `manifold_reserve_ids`, MeshGL accessors
  `run_original_id`, `run_index`, `face_id`, and `manifold_cross_section_offset(cs, delta, join_type,
  miter_limit, quality)` plus 2D booleans and hull. There is an execution context with
  `manifold_execution_context_cancel` and `_progress`.
- `CircularQuality.segments`: "A Sphere rounds it up to a multiple of four" (`include/manifold/
  common.h`). Consequence: Manifold's own sphere cannot honour an arbitrary `segments` value, so the
  seed's primitives must be tessellated outside Manifold.
- `manifold.h` class comment: Manifolds "keep track of their relationships to their inputs, via
  OriginalIDs and the faceIDs and transforms accessible through MeshGL". This is the hook for face
  provenance. How IDs behave through each operation was not tested [U].
- README: "guaranteed manifold output"; inputs must be manifold. README also warns that STL loses
  topology and recommends 3MF.
- No fillet, chamfer, shell or BREP. No STEP.
- Java bindings: none on Maven Central under `manifold3d`; an external binding exists at
  https://github.com/CommonWealthRobotics/manifold3d-java (Apache-2.0, desktop natives only) [V-sub].
- No evidence was found of anyone building Manifold for Android. Binary size is not published. [U]

### Alternatives

| Candidate | Facts | Status |
|---|---|---|
| manifold-rust | Pure Rust port of Manifold; crate 0.19.10; Apache-2.0; rust-version 1.77; workspace has an `ffi` member; single maintainer (MatterHackers). https://github.com/larsbrubaker/manifold-rust | [V-lead] |
| manifold-rust parity | README says it ports C++ v3.5.4 and passes the ported tests; the Manifold README endorses it | [V-sub] |
| manifold-csg | Rust bindings over the C++ library, Apache-2.0 or MIT. https://github.com/zmerlynn/manifold-csg | [V-sub] |
| csgrs | MIT mesh CSG in Rust. https://github.com/timschmidt/csgrs. Robustness unknown | [V-sub] / [U] |
| truck | Apache-2.0 BREP/NURBS kernel in Rust, active. https://github.com/ricosjp/truck. STEP and fillet status not confirmed | [V-sub] / [U] |
| fornjot | README: "This project has been shut down". https://github.com/hannobraun/fornjot | [V-sub] |
| opencascade-rs | LGPL-2.1 bindings, "a major work in progress". https://github.com/bschwind/opencascade-rs | [V-sub] |
| OpenCascade (OCCT) | LGPL-2.1 with Open CASCADE exception 1.0, which only covers object code that incorporates header material. https://raw.githubusercontent.com/Open-Cascade-SAS/OCCT/master/OCCT_LGPL_EXCEPTION.txt | [V-lead] |
| OCCT version | Latest release tag V8_0_2. https://github.com/Open-Cascade-SAS/OCCT/releases | [V-sub] |
| OCCT on Android | Official Android build docs, binary size, startup cost: not confirmed | [U] |
| JCSG | BSP CSG in Java, Maven 0.5.7 (2018). https://github.com/miho/JCSG. Licence text not read; BSP CSG gives no manifold guarantee | [V-sub] / [U] |
| JTS | 1.20.0 (2024-08-30), 2D only. https://github.com/locationtech/jts. Licence (EPL-2.0 / EDL-1.0) not read | [V-sub] / [U] |
| libfive, CGAL | Not researched | [U] |

## 4. Sketch constraint solvers

| Candidate | Facts | Status |
|---|---|---|
| FreeCAD planegcs | `GCS.h` carries `SPDX-License-Identifier: LGPL-2.1-or-later`; C++ with Eigen. https://github.com/FreeCAD/FreeCAD/blob/main/src/Mod/Sketcher/App/planegcs/GCS.h | [V-sub] |
| planegcs standalone | WASM build with TypeScript wrapper, LGPL-2.1; solvers DogLeg, Levenberg-Marquardt, BFGS, SQP; QR for rank analysis; ships a solver manual PDF. https://github.com/tektyra-labs/planegcs | [V-sub] |
| SolveSpace slvs | "distributed under the terms of the GPL v3 or later". https://github.com/solvespace/solvespace | [V-sub] |
| ezpz | MIT, Rust, crate 0.2.29, early. https://github.com/KittyCAD/ezpz. Constraint coverage unknown | [V-sub] / [U] |
| ojAlgo 58.2.0 | MIT (POM) | [V-sub] |
| Apache Commons Math 3.6.1 | Apache-2.0, jar from 2016, has `LevenbergMarquardtOptimizer` | [V-sub] |
| Pure Kotlin or Java geometric constraint solver, permissive, maintained | None found | [V-sub] |

Standard method (Newton or Levenberg-Marquardt on constraint residuals, rank-revealing QR of the
Jacobian for degrees of freedom and for redundant or conflicting constraints) is described by the
planegcs README; the lead did not read the solver manual [U].

## 5. FreeCAD inventory

- Current stable FreeCAD is 26.3, published 2026-12-03.
  https://api.github.com/repos/FreeCAD/FreeCAD/releases/latest [V-sub]. FreeCAD 1.0 was released
  2024-11-18. https://wiki.freecad.org/Release_notes_1.0 [V-sub]
- Workbenches listed by the wiki: Assembly, BIM, CAM, Draft, FEM, Inspection, Material, Mesh, OpenSCAD,
  Part, PartDesign, Points, Reverse Engineering, Robot, Sketcher, Spreadsheet, Surface, TechDraw and
  others. https://wiki.freecad.org/Workbenches [V-sub]. Sheet Metal is an addon [U].
- PartDesign (https://wiki.freecad.org/PartDesign_Workbench) [V-sub]: Body with cumulative features.
  Additive: Pad, Revolution, Loft, Pipe, Helix, primitives (box, cylinder, sphere, cone, ellipsoid,
  torus, prism, wedge). Subtractive: Pocket, Hole, Groove, Loft, Pipe, Helix, primitives. Dress-up:
  Fillet, Chamfer, Draft, Thickness. Patterns: Mirror, Linear, Polar, Multi-Transform. Shape binders.
  26.3 adds Toggle Suppressed.
- Sketcher (https://wiki.freecad.org/Sketcher_Workbench) [V-sub]: line, polyline, point, circle, arc,
  ellipse, rectangle variants, slot, polygons; construction geometry; external projection; trim,
  extend, split, fillet, chamfer, mirror, array, offset. Constraints: coincident, point on object,
  horizontal, vertical, parallel, perpendicular, tangent, equal, symmetric, block, lock, refraction,
  distance (and horizontal, vertical), radius, diameter, angle; reference (non-driving) dimensions;
  named constraints usable in expressions. B-splines in the Sketcher: [U].
- Expressions (https://wiki.freecad.org/Expressions) [V-sub]: any property can be bound; unit aware
  (`2mm + 4mm` valid, `2mm + 4` invalid); references `Object.Property`, spreadsheet aliases.
- Topological naming: realthunder's algorithm landed in 1.0; the wiki says the problem is not
  completely solved. https://wiki.freecad.org/Topological_naming_problem [V-sub]
- FCStd is a zip with `Document.xml`, `GuiDocument.xml`, thumbnails and `.brep` files.
  https://wiki.freecad.org/File_Format_FCStd [V-sub]. Importing it needs a BREP kernel for the shapes.
- No survey evidence on hobbyist usage was found. The feature ranking in SPEC.md is the lead's
  judgement, not data.

## 6. Rendering and input

- `AndroidExternalSurface` gives a dedicated `Surface` for OpenGL or Vulkan content inside Compose.
  https://developer.android.com/reference/kotlin/androidx/compose/foundation/AndroidExternalSurface.composable
  [V-sub]
- Compose `Canvas` is 2D drawing.
  https://developer.android.com/develop/ui/compose/graphics/draw/overview [V-sub]
- Filament: `filament-android` 1.82.0 on Maven Central; Java API over JNI; licence and AAR size not
  read. https://github.com/google/filament [V-sub] / [U]
- Minimum touch target 48dp.
  https://developer.android.com/develop/ui/compose/accessibility/api-defaults [V-sub]
- Stylus: `FLAG_CANCELED` since API 33 for palm rejection; `androidx.input.motionprediction` reduces
  perceived latency.
  https://developer.android.com/develop/ui/compose/touch-input/stylus-input/advanced-stylus-features
  [V-sub]
- Paparazzi renders on the JVM without a device (Apache-2.0); Roborazzi runs on Robolectric.
  https://github.com/cashapp/paparazzi, https://github.com/takahirom/roborazzi [V-sub]. Neither is
  expected to capture GL surfaces [U].
- Not verified at all [U]: ANGLE as default GL driver; "OpenGL ES is not deprecated on Android";
  gesture conventions of Onshape, Shapr3D, Fusion, Nomad Sculpt (no help pages were fetched); Pixel 8
  Pro lacking an active stylus digitizer; `GLSurfaceView` documentation (long-standing API, page not
  fetched); every rendering technique in SPEC.md section 7 (standard practice, not sourced).

## 7. Prior art, formats, storage

- Storage Access Framework: `ACTION_OPEN_DOCUMENT`, `ACTION_CREATE_DOCUMENT` since API 19.
  https://developer.android.com/guide/topics/providers/document-provider [V-sub]
- 3MF core specification repository is BSD-2-Clause.
  https://raw.githubusercontent.com/3MFConsortium/spec_core/master/LICENSE [V-lead]. Package layout
  (OPC zip, `3D/3dmodel.model`, `unit` attribute) was not read from the spec [U].
- Binary STL layout (80-byte header, uint32 count, 50 bytes per triangle): well known, no source
  fetched [U].
- Prior-art table (OpenSCAD GPL-2, SolveSpace GPL-3, Dune 3D GPL-3, JSCAD MIT, CadQuery and build123d
  Apache-2.0, Replicad and CascadeStudio MIT, Chili3D AGPL-3.0, CADmium, Zoo modeling-app MIT, existing
  Android CAD apps): the subagent hit rate limits; every licence and kernel in that list is [U]. The
  spec reuses no code from any of them, so nothing rests on it.
- STEP, DXF, glTF details: [U].

## 8. Licences and distribution

- F-Droid inclusion policy (https://f-droid.org/docs/Inclusion_Policy/) [V-lead]: apps must be FLOSS;
  binary dependencies must come from source or from trusted repositories (Maven Central, Google Maven
  and others are named) and be freely licensed; Google Play Services, Firebase and proprietary
  tracking are forbidden; the build needs a fully FLOSS toolchain; the Android SDK may be used as an
  official prebuilt; apps should have been developed in public for six months unless exceptions apply.
  How the policy treats the NDK specifically was not read [U].
- Licensee (https://github.com/cashapp/licensee), Apache-2.0, fails the build on a dependency whose
  SPDX licence is not allow-listed [V-sub].
- Jazzer (https://github.com/CodeIntelligenceTesting/jazzer), Apache-2.0, host JVM fuzzing [V-sub].
- Licence compatibility statements (Apache-2.0 with MIT, BSD, BSL-1.0, MPL-2.0, LGPL-2.1, GPL-3): from
  general knowledge [U]. The chosen dependency set is Apache-2.0 only apart from JUnit 4 (EPL-1.0, test
  scope) so little rests on this.

## 9. Things the design assumes that nobody has tested

1. Manifold v4.0.0 cross-compiles with NDK r30 for arm64-v8a and runs on the Pixel 8 Pro.
2. AGP 9.5.3 + Gradle 9.8.1 + Kotlin 2.5.0 work together on JDK 25.0.5.1.
3. AGP 9.5.3 accepts the local `android-37.0` platform for `release(37)`.
4. AGP will use the SDK's CMake 4.1.2 when pinned.
5. Manifold `faceID` and `originalID` survive booleans in a way that supports face references.
6. Every performance target in SPEC.md.
