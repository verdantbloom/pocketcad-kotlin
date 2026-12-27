> **Shared format:** [../SPEC.md](https://github.com/verdantbloom/pocketcad/blob/main/SPEC.md) overrides anything below that disagrees with it.
> This track's required changes are listed in [../RECONCILIATION.md](https://github.com/verdantbloom/pocketcad/blob/main/RECONCILIATION.md).
> **Licence:** settled as 0BSD for this project's own code. Dependencies keep their own licences.

# pocketcad cad-kotlin: specification

Track: FreeCAD-style parametric CAD for Android phones, in Kotlin. Free and open source.
Companions: `RESEARCH.md` (sources, and what is unverified) and `SHARED.md` (requests to the shared
document format). Seed: `../SPEC.md` (format v1). Date: 2026-12-26.

M0 has been built, M1 except for the parts listed in section 13, from M2 the sketcher, pad and pocket, and
> from M4 rounds and bevels. Section 13
records what was found and where the app differs from the plan. Everything else is still a plan.

## 1. Goals and non-goals

### Goals

1. A phone-first parametric solid modeller: build a part from sketches and features, change a number,
   and the part rebuilds.
2. Open and save the shared pocketcad document; every v1 document opens, and a document that uses only
   v1 features is saved as v1.
3. Results are always closed solids fit for 3D printing: export STL and 3MF.
4. Works offline, no account, no proprietary dependency. The internet is used only for feedback that the
   user sends. Suitable for F-Droid.
5. A geometry core that runs on a plain JVM, so most tests run on the build machine without a device.
6. Usable one-handed on a 6.7 inch screen; scales up to tablets and stylus later.

### Non-goals

- Feature parity with FreeCAD. No FEM, CAM, BIM, TechDraw sheets, Python scripting or workbenches.
- Exact BREP geometry in the first five milestones. The solid kernel is mesh based, so curved faces are
  faceted at a chosen resolution, and there are no NURBS surfaces.
- STEP, IGES and full FCStd import before the M6 decision gate.
- Cloud sync, collaboration, accounts, telemetry.
- Mesh sculpting and polygon modelling (the mesh tracks own that).
- iOS or desktop builds from this track. The core module is kept free of Android so that door stays
  open, but nothing is promised.

## 2. Features and milestones

Priority reflects value on a phone against cost on a mesh kernel. The ranking is the track lead's
judgement; no usage data was found (RESEARCH.md section 5).

| Milestone | Theme | Contents |
|---|---|---|
| M0 | End to end | Gradle project builds on this machine; v1 document parse and validate; Kotlin tessellators; Manifold through JNI for booleans; GLES 3 shaded orbit view; open bundled samples and a file; binary STL export; conformance tests on host and on the phone |
| M1 | Parametric editor on v1 | Feature tree; add, edit, delete, reorder, suppress every v1 feature; numeric keypad; live rebuild; undo and redo; save and autosave; error display per feature; edge rendering; fit, standard views |
| M2 | Sketcher and pad | Datum planes; 2D sketch mode (line, polyline, rectangle, circle, arc, point, construction); constraints and a solver with degrees-of-freedom display; pad, pocket, revolve, groove; format v2 read and write |
| M3 | Parameters and repetition | Named parameters and expressions; hole feature; cone and torus; linear and polar pattern; mirror; face picking and sketch on a planar face; measure (distance, angle, volume, mass); section view; 3MF and OBJ export |
| M4 | Shaping and exchange | Sketch fillet, chamfer, trim, offset; edge chamfer and fillet within stated limits; shell; loft; sweep; text; STL and 3MF mesh import as a body; SVG sketch import and export; DXF sketch export |
| M5 | Product | Tablet and foldable layouts; stylus; multiple bodies with colours; app registered as handler for `.pocketcad`; accessibility pass; performance pass; licence screen; F-Droid metadata and a reproducible release build |
| M6 | Decision gate | Prototype a BREP side kernel (OCCT or truck) for STEP and true fillets; measure size, build cost and licence impact; go or no-go |

### Feature detail by priority

P0 (M0 to M1): box, cylinder, sphere, extrude, transform, union, subtract, intersect; parameter edit;
orbit, pan, zoom; save, load, STL.

P1 (M2 to M3): sketch with constraints, pad, pocket, revolve, groove, hole, patterns, mirror,
parameters with expressions, sketch on face, measure, 3MF.

P2 (M4): dress-up features, loft, sweep, text, mesh import, SVG and DXF.

P3 (M5 and later): bodies, assemblies of rigid placed bodies, stylus, tablets.

Not planned: everything under non-goals.

### What a mesh kernel cannot do well, stated up front

- Fillet and chamfer on arbitrary edges. M4 offers: fillet and chamfer in the sketch (exact); chamfer
  and fillet on edges that come from a pad's start or end outline or from a straight convex edge
  between two planar faces, built by subtracting a swept cutter. Other edges report "not supported on
  this edge". No silent approximation.
- Shell: built from 2D offset for pads and from Minkowski difference for general solids, which is slow;
  M4 limits it to solids under a triangle budget and says so.
- Curved faces are facets. Each curved feature has `segments`; a document-level default is offered.

## 3. Architecture

```
app (Android, Compose UI)
 ├── render (Android library, GLES 3.0, no Compose)
 ├── kernel-android (Android library: CMake build of the native kernel for arm64-v8a)
 ├── kernel-jni (plain JVM: Kotlin `external` declarations and the Kernel implementation)
 └── core (plain JVM, no Android, no JNI)
```

### Modules

| Module | Plugin | Contents | Depends on |
|---|---|---|---|
| `core` | `kotlin("jvm")` | Document model, JSON read and write, validation, migration v1 to v2, expression evaluator, tessellators for primitives and sketches, sketch solver, evaluation graph and cache, `Kernel` interface, mesh utilities (closedness, volume, bounding box, BVH, ray pick, feature edges), exporters and importers | kotlinx-serialization-json, kotlinx-coroutines-core |
| `kernel-jni` | `kotlin("jvm")` | `ManifoldKernel : Kernel`, `external fun` declarations, native handle lifetime; Gradle `Exec` tasks that build the same native code for the host so JVM tests can load it | core |
| `kernel-android` | `com.android.library` | `externalNativeBuild` CMake target producing `libpocketcad_kernel.so`; no Kotlin logic | kernel-jni |
| `render` | `com.android.library` | Renderer, camera, shaders, GPU buffers, grid, axes, picking glue | core |
| `app` | `com.android.application` | Compose screens, view models, storage, gestures | all |
| `native/` | CMake | `pocketcad_jni.cpp` glue and `third_party/manifold` at a pinned tag | Manifold |
| `fixtures-local/` | none | Track-local conformance documents until the shared `fixtures/` exists | none |
| `benchmark` (M5) | `com.android.test` | androidx.benchmark microbenchmarks | core, kernel |

Why `core` and `kernel-jni` are plain JVM modules: a class with `external fun` and
`System.loadLibrary` runs the same on HotSpot and on ART, so the whole geometry path, including
booleans, is testable with `./gradlew test` on the build machine. Kotlin Multiplatform was considered
and rejected for now: its Android library plugin cannot do native builds (RESEARCH.md section 2), and
no second target is planned.

### Threads

- Main thread: Compose UI and input.
- Kernel thread: one single-thread coroutine dispatcher owns every native handle. Evaluation jobs are
  cancellable; a newer edit cancels the running rebuild through Manifold's execution context where
  the operation supports it, and between features otherwise.
- GL thread: owned by `GLSurfaceView`; receives immutable mesh snapshots.

### Evaluation

- The feature list is a DAG by construction (inputs refer to earlier features only).
- Each feature gets a content hash from its type, resolved parameter values and its inputs' hashes.
- The cache maps hash to a kernel handle plus derived data (bounding box, volume, render mesh).
  Editing a feature re-evaluates only it and its dependents. The cache has a byte budget and evicts
  least recently used entries that are not on the path to the root.
- Only features reachable from the shown roots are evaluated; all features are validated.
- A failing feature marks itself and its dependents as failed with a readable message; the last good
  result stays on screen, dimmed.
- While a number is being dragged, curved features evaluate at reduced `segments` (preview quality)
  and re-evaluate at full quality on release.

### JNI boundary

- Coarse calls only: one JNI call per feature operation, never per vertex.
- Handles are `Long` wrapped in a Kotlin class with `close()`; ownership is the evaluation cache, so
  lifetime is explicit. A leak detector in debug builds counts live handles. `java.lang.ref.Cleaner`
  is not relied on.
- Meshes cross as direct `ByteBuffer`s in native byte order: `double` xyz positions, `int` triangle
  indices, `int` per-triangle face id, plus the run table mapping triangle ranges to original ids.
- Native errors return a status code and message; the Kotlin side throws `KernelException`. No C++
  exception crosses the boundary.
- The glue is written against Manifold's C API (`manifoldc.h`), whose functions were read at the
  pinned tag (RESEARCH.md section 3).

## 4. Kernel decision

### Decision

Manifold v4.0.0 (C++17, Apache-2.0), compiled from source with the NDK into one static-linked shared
library `libpocketcad_kernel.so`, called through a thin JNI layer. All primitive and sketch
tessellation is done in Kotlin in `core` and handed to Manifold as indexed meshes; Manifold does
booleans, 2D offset, hull, Minkowski, slicing and ray queries.

CMake settings: `MANIFOLD_CBIND=ON`, `MANIFOLD_TEST=OFF`, `MANIFOLD_PAR=OFF`, `MANIFOLD_PYBIND=OFF`,
`BUILD_SHARED_LIBS=OFF`, `MANIFOLD_DOWNLOADS=OFF`; `ANDROID_STL=c++_static`; ABI `arm64-v8a` only in
M0 (add `x86_64` when an emulator is wanted). `MANIFOLD_PAR` stays off until M5, where TBB is weighed
against binary size.

### Why

- Guaranteed manifold output matches the seed's conformance rule (closed mesh, volume, bounding box).
- Apache-2.0 and, at v4.0.0, no required dependencies, so the licence story is one licence.
- The C API already covers what M0 to M4 need: booleans, extrude, revolve, 2D offset, hull, Minkowski,
  refine, slice, split by plane, ray cast, volume, and face provenance ids.
- One C++ library with plain CMake fits the installed toolchain (NDK r30, SDK CMake 4.1.2 with ninja).
  No new toolchain is needed. The Rust alternative needs an Android target that is not installed.
- The same library is available to the sibling tracks, which helps cross-track agreement.

### Why tessellate in Kotlin and not use Manifold's primitives

- The seed fixes the cylinder's vertex positions; the format must fix the sphere's too (SHARED.md A1).
  Manifold's sphere rounds `segments` up to a multiple of four, so it cannot implement an arbitrary
  shared definition.
- Tessellators assign the face tags used for references (section 5).
- They are pure functions, testable on the host against formulae, with no JNI.

### Rejected alternatives

| Alternative | Reason for rejection |
|---|---|
| Pure Kotlin booleans (own BSP or a port of JCSG) | Robust mesh booleans are a research-sized problem; BSP CSG gives no manifold guarantee, so conformance would fail on hard cases. Kept only as a possible last-resort fallback for M0 |
| manifold-rust through JNI | Single maintainer, young, tracks an older upstream version; needs `rustup target add aarch64-linux-android` and a cargo-ndk step, which are installs this machine does not have. First fallback if the C++ build fails on the NDK |
| OpenCascade through JNI | The only candidate with fillets, shells and STEP, but LGPL-2.1 obligations, a heavy build, unknown size and startup cost on a phone, and no confirmed Android build path. Revisited at M6 as a side kernel, not as the main one |
| truck (Rust BREP) | Permissive and interesting; maturity for fillets and STEP unconfirmed; Rust toolchain cost as above. Candidate at M6 |
| CommonWealthRobotics manifold3d-java | Desktop natives only; adds a third-party layer over the same library |
| SolveSpace kernel and solver | GPL-3 would fix the app's licence; own NURBS kernel with known boolean limits |
| libfive, CGAL | Not researched; CGAL's licensing is known to be mixed GPL and LGPL (unverified) |

### Sketch solver decision

A solver written in Kotlin in `core`: Levenberg-Marquardt on constraint residuals with analytic
Jacobians, dense matrices, and a rank-revealing QR (column pivoting) for degrees of freedom and for
flagging redundant and conflicting constraints. Sketches on a phone are small (target up to 300
unknowns), so dense algebra is enough and no library is needed. If the hand-written linear algebra
proves weak, EJML 0.46.1 (Apache-2.0) is the fallback. planegcs (LGPL-2.1, C++ with Eigen) and slvs
(GPL-3) were rejected on licence and build weight; ezpz (MIT, Rust) on toolchain and maturity.

## 5. Data model

### On disk

The shared pocketcad JSON. v1 as in the seed; v2 as proposed in `SHARED.md` section B. File extension
`.pocketcad`, with `.json` also accepted on open. MIME type `application/vnd.pocketcad+json`
(unregistered, proposed).

Rules this app follows:

- Reads v1 and v2. Rejects a higher `version`, and any `requires` entry it does not know, with a
  readable error.
- Writes the lowest version that can represent the document.
- Preserves unknown fields and other apps' `extras` byte-for-value on round trip.
- Stores its own view state (camera, colours, preview quality) under `extras["cad-kotlin"]`.
- All v1 rejections are implemented exactly as listed in the seed, each with a message naming the
  feature id and field.

### In memory (`core`)

```
Document(name, version, params: List<Param>, features: List<Feature>, roots: List<FeatureId>,
         extras: JsonObject, unknown: JsonObject)
Feature  = sealed interface; one data class per type; common: id, label, suppressed, unknown
Scalar   = Literal(Double) | Expr(source: String, ast)          // any numeric field
Param(name, expr: Scalar, comment)
Sketch(plane: PlaneRef, entities: List<Entity>, constraints: List<Constraint>, segments)
FaceRef(feature: FeatureId, tag: String)
Mesh(positions: DoubleArray, triangles: IntArray, faceIds: IntArray, faceTags: List<FaceTag>)
EvalResult = Solid(handle, mesh, bbox, volume) | Failed(featureId, message)
```

- The document is an immutable value. Every edit produces a new document; undo and redo are a bounded
  stack of documents (structural sharing keeps this cheap).
- JSON is parsed to `JsonObject` and mapped to feature classes by hand, keyed on `type`, so unknown
  fields can be kept without depending on serializer behaviour that was not verified.
- Units: millimetres and degrees internally. Display units (mm or inch) are a view setting.

### Face tags and references

Each tessellator labels every triangle with a face tag (`z+`, `side`, `side:l3`, `start`). Tags map
to Manifold face ids on the way in, and are recovered on the way out through the run table (original
id gives the source feature, face id gives the tag). A reference is `{feature, tag}`; see `SHARED.md`
B5. Whether Manifold keeps these ids through every operation as needed is untested; M3 starts with a
spike on it. If it fails, the fallback is geometric re-identification (plane equation and centroid
match), which is weaker.

## 6. UI and interactions

Phone portrait first. Compose with Material 3. One activity.

### Screens

1. **Documents**: recent files, new, open (system picker), bundled examples.
2. **Model**: the 3D view fills the screen. A bottom sheet holds the feature tree at three detents
   (peek: current feature and status; half: tree; full: tree with parameters). A bottom tool bar holds
   add-feature, undo, redo, view menu. Everything interactive sits in the lower half of the screen.
3. **Feature editor**: a sheet with the feature's fields; each numeric field opens the keypad.
4. **Sketch** (M2): the view locks to the sketch plane, orthographic; tool strip at the bottom;
   constraint chips; degrees-of-freedom counter; done and cancel.
5. **Parameters** (M3): table of names, expressions, values.
6. **Export and share**; **Settings**; **Licences**.

### 3D view gestures

| Gesture | Action |
|---|---|
| One-finger drag | Orbit (turntable, Z stays up) |
| Two-finger drag | Pan |
| Pinch | Zoom about the pinch centre |
| Two-finger twist | Off by default (roll breaks Z-up); a setting enables it |
| Double tap | Fit view; on a face, look at that face |
| Tap | Select feature under the finger (M1), face or edge (M3) |
| Long press | Context menu for the selection |

These follow common practice in mobile 3D apps; no vendor documentation was checked (RESEARCH.md
section 6), so the mapping is adjustable in settings and is revisited after M1 hands-on use.

### Precise input on a small screen

- Numbers are never set by dragging alone. Tapping a value opens a custom keypad sheet with digits,
  sign, decimal point, `+ - * / ( )`, unit toggle, and from M3 a row of parameter names. The field
  accepts an expression.
- Drag handles on the selected feature (arrow for a length, arc for an angle) give coarse changes with
  snapping to round values; the keypad gives exact ones.
- Picking uses a touch radius: the nearest candidate within 24 dp of the touch wins, with vertex over
  edge over face priority and a selection filter chip to restrict the kind.
- In sketch mode, a loupe appears above the finger while dragging a point, with an offset cursor so the
  finger does not hide the target. Snaps: endpoints, midpoints, centres, horizontal and vertical, grid.
  Snaps create constraints automatically; a setting turns that off.
- Touch targets are at least 48 dp.

### Sketch workflow (M2)

Pick a plane (XY, XZ, YZ or a datum), draw with the tools, constraints appear as chips next to the
geometry, dimension by tapping an entity then the dimension tool then typing a value. Colour states:
under-constrained, fully constrained, conflicting. The counter shows remaining degrees of freedom.
Dragging an under-constrained point solves live.

### Errors

A failed feature shows a warning icon in the tree and the message in its editor. The model view keeps
the last good result. Load errors show the message and offer to open the file read-only as text.

### Storage

Storage Access Framework for open and save-as (`ACTION_OPEN_DOCUMENT`, `ACTION_CREATE_DOCUMENT`);
persisted URI permissions for recent files; autosave of the working copy to app-private storage with
write-to-temp-then-rename; sharing exports through `FileProvider`. No storage permission is
requested.

### Feedback

A form in the menu sends a message, and a picture of the app's own window if the user leaves it ticked, to the
project's feedback service, which files a public GitHub issue. The form says so beside Send, and nothing is sent
before Send is tapped. Document contents, file names and device identifiers are never included. Reports that cannot
be sent wait in a small queue that is left out of backups. `INTERNET` is requested for this alone, and cleartext
traffic is blocked.

### Later

Tablets and foldables: tree as a side pane (window size classes). Stylus: tool type detection so pen
draws and fingers navigate, palm rejection, hover preview. Secondary because the test phone is not
expected to have an active digitizer (unverified).

## 7. Rendering

- OpenGL ES 3.0 through `android.opengl.GLES30` in Kotlin, on a `GLSurfaceView` hosted in Compose with
  `AndroidView`, render mode on demand (draw only when something changed, for battery).
  `AndroidExternalSurface` is the documented Compose-native alternative and is the fallback if
  `GLSurfaceView` composes badly with sheets.
- Rejected: Vulkan (more code for no CAD benefit at this scale), Filament (a PBR engine; edge overlay
  and picking would fight it; adds a large dependency), Compose Canvas (2D only; used for sketch
  overlays, dimensions and the loupe).
- Shading: flat, with normals from screen-space derivatives in the fragment shader, so vertices are
  not duplicated per face. One directional head light plus ambient. Per-body colour.
- Edges: line segments along boundaries between different face tags, plus edges whose dihedral angle
  exceeds a threshold within one tag. Drawn after faces with polygon offset on the faces.
- Picking: on the CPU in `core`, a ray against a BVH over the render mesh, returning triangle, face tag
  and feature. This is testable on the host and avoids GPU read-backs. Edge and vertex picking use
  screen-space distance to projected candidates.
- Camera: turntable orbit, orthographic by default with a perspective toggle, standard views, fit.
- Extras by milestone: ground grid and axis triad (M0), selection highlight (M1), sketch plane overlay
  (M2), section plane by fragment discard with capped display (M3), 4x MSAA when the config offers it
  (M1), transparent bodies with simple back-to-front sorting per body (M5).
- GPU data: 32-bit float positions, 32-bit indices, uploaded once per changed solid.

## 8. Import and export

| Format | Direction | Milestone | Notes |
|---|---|---|---|
| pocketcad JSON v1 | read, write | M0 read, M1 write | The seed format |
| pocketcad JSON v2 | read, write | M2 | Subject to reconciliation (`SHARED.md`) |
| STL binary | export | M0 | 80-byte header, count, 50 bytes per triangle; computed normals |
| STL binary and ASCII | import as mesh body | M4 | Welded by position; must be closed or the import reports why |
| 3MF | export M3, import M4 | | Zip plus XML written in Kotlin with `java.util.zip`; keeps indexed topology and units. Layout to be confirmed against the specification before M3 |
| OBJ | export | M3 | Trivial |
| SVG | sketch import and export | M4 | Paths with lines and arcs; curves flattened on import |
| DXF | sketch export, later import | M4 | Lines, arcs, circles, polylines only |
| glTF 2.0 (.glb) | export | M5 | For viewers |
| STEP | none before M6 | M6 gate | Needs a BREP kernel; tessellated STEP export is an option to study |
| FCStd | none | not planned | Shapes are BREP files; needs OpenCascade |
| OpenSCAD .scad | none | not planned | |

All writers and readers live in `core` and are covered by host tests.

## 9. Performance targets

These are targets to design against, not measurements. The benchmark module (M5) and simple timing
tests (from M0) record the real numbers on the Pixel 8 Pro; the targets are then revised.

| Measure | Target |
|---|---|
| Cold start to first frame of the last document | under 1.5 s |
| Parse, validate and evaluate a 20-feature v1 document, 64 segments | under 300 ms |
| One boolean of two solids with 10 000 triangles each | under 50 ms |
| Rebuild after editing one parameter, preview quality | under 100 ms for the typical case |
| Orbit frame rate at 500 000 triangles with edges | 60 frames per second |
| Sketch solve, 100 constraints | under 16 ms, so dragging stays live |
| Pick | under 5 ms at 500 000 triangles |
| Memory for a 1 000 000 triangle model | under 400 MB total |
| Download size, arm64 only | under 15 MB, native library under 4 MB (Manifold's size is not published) |
| Battery | no rendering and no kernel work while idle |

## 10. Test plan

### Layers

1. **Host unit tests** (`./gradlew test`, JUnit 4 with `kotlin.test`): parser, validation, every
   rejection rule, expressions, tessellators against closed-form volume and bounding box, mesh
   utilities, exporters (re-read and compare), solver, BVH picking, round trip with unknown fields.
2. **Host kernel tests**: `kernel-jni` builds the native library for x86_64 with the system compiler
   and runs the same `Kernel` contract tests and the conformance suite on the JVM.
3. **Conformance**: every document in `fixtures-local/` and, once it exists, the shared `fixtures/`.
   Pass means: indexed mesh closed (every directed edge matched once by its opposite), volume and
   bounding box within 1e-3 relative of expected values that come from formulae, never from an app.
4. **Property tests** (Kotest property, from M1): random valid documents never crash and always yield
   a closed mesh or a readable error; `union(a, b)` volume is at most the sum; `subtract(a, a)` is
   empty; transforms preserve volume; save then load is identity.
5. **Device tests** (`./gradlew :app:connectedDebugAndroidTest`, AndroidJUnitRunner): the conformance
   suite again on arm64 through the real `.so`; a Compose UI test that opens a sample and exports;
   a render test that draws to an offscreen framebuffer, reads pixels, and compares with a golden
   image within a tolerance.
6. **Fuzzing** (Jazzer on the host, from M2): the document parser and the STL and 3MF importers.
7. **Benchmarks** (androidx.benchmark, M5): the table in section 9.
8. **Manual checklist** per milestone on the phone, kept in the repository.

Golden meshes copied from our own output are allowed only as regression guards and are labelled as
such; they never count as conformance.

### Acceptance criteria per milestone

**M0**

- `./gradlew :app:assembleDebug` succeeds on this machine from a clean checkout with no network beyond
  dependency download.
- `./gradlew test` passes: all v1 rejection rules; cylinder, box, sphere, extrude volumes match
  formulae within 1e-9 relative before any boolean; at least 12 local fixtures pass conformance through
  host-built Manifold, including: box minus cylinder, union of overlapping boxes, intersect of sphere
  and box, a transformed extrude with clockwise input, a nested subtract with three tools, and five
  documents that must be rejected.
- `./gradlew :app:connectedDebugAndroidTest` passes on the Pixel 8 Pro, running the same fixtures
  through the arm64 library.
- `llvm-readelf -lW` on `libpocketcad_kernel.so` shows LOAD segments aligned to 0x4000.
- On the phone: the app opens a bundled sample, orbits, pans and zooms smoothly, opens a v1 file from
  the system picker, shows a readable error for a broken file, and exports a binary STL whose triangle
  count and volume match the evaluated mesh when read back by the host test tool.
- `INTERNET` is the only permission the app asks for, used only by the feedback form; cleartext traffic is blocked.

**M1**

- Every v1 feature can be created, edited, reordered within the earlier-inputs rule, suppressed and
  deleted from the UI; deleting a feature that others use is refused with a message naming them.
- A document made in the app round-trips through save and load to an equal document.
- Undo and redo restore exact prior documents across 50 steps.
- Killing the app mid-edit and reopening recovers the autosaved state.
- An edit to one feature re-evaluates only that feature and its dependents (asserted by a counter in a
  host test).
- Edges render; selection highlights the tapped feature.

**M2**

- Solver host tests: at least 40 sketches with known solutions converge to residual under 1e-9;
  degrees of freedom are reported correctly for under-, fully and over-constrained cases; conflicting
  constraints are named.
- Pad, pocket, revolve and groove fixtures pass conformance with expected values from formulae (prisms
  and solids of revolution of the tessellated profile).
- v2 documents round-trip; v1-only documents are still written as version 1; a v2 file with an unknown
  `requires` entry is refused with a message.
- On the phone: draw a constrained rectangle with a circle inside, pad it, change one dimension, and
  the solid updates; the whole flow is covered by one Compose UI test.

**M3**

- Expression fixtures evaluate to expected values within 1e-12 relative; cycles and unknown names are
  readable errors.
- Changing one parameter rebuilds every dependent feature.
- Pattern, mirror and hole fixtures pass conformance.
- A sketch placed on a face follows that face when an earlier parameter changes (fixture set of at
  least 10 cases); a lost reference is reported on the feature, and the document still loads.
- 3MF export re-imports in the host test with the same volume and triangle count.

**M4**

- Each dress-up feature either produces a closed solid passing its fixture or reports "not supported
  on this edge"; never a non-closed result.
- Imported STL and 3MF bodies take part in booleans.
- SVG export of a sketch re-imports to the same geometry within 1e-6 mm.

**M5**

- Section 9 targets measured and either met or revised with reasons.
- TalkBack can reach every control; all targets are at least 48 dp.
- Release build is reproducible from a tagged source tree by a documented command; licence screen
  lists every dependency.

**M6**

- A written comparison with measured library size, build time and one STEP round trip, and a decision.

## 11. Licences

App code: Apache-2.0 proposed (open question 1).

| Dependency | Version | Licence | Scope | Verified |
|---|---|---|---|---|
| Manifold | v4.0.0 | Apache-2.0 | native, shipped | yes, LICENSE file and tag |
| Kotlin standard library | 2.5.0 | Apache-2.0 | shipped | version yes; licence from general knowledge |
| kotlinx-serialization-json | 1.13.0 | Apache-2.0 | shipped | yes |
| kotlinx-coroutines core and android | 1.11.0 | Apache-2.0 | shipped | version yes; licence from general knowledge |
| Jetpack Compose (BOM) | 2026.12.00 | Apache-2.0 | shipped | version yes; licence from general knowledge |
| androidx activity-compose, lifecycle, core-ktx | 1.13.1, 2.11.1, 1.20.0 | Apache-2.0 | shipped | versions yes; licence from general knowledge |
| Android NDK C++ runtime (libc++, static) | NDK r30 | Apache-2.0 with LLVM exception | shipped inside the native library | not verified |
| Android Gradle Plugin | 9.5.3 | Apache-2.0 | build | version yes; licence from general knowledge |
| Gradle | 9.8.1 (wrapper) | Apache-2.0 | build | version yes; licence from general knowledge |
| JUnit 4 | 4.13.2 | EPL-1.0 | test | version yes; licence from general knowledge |
| androidx.test runner, ext-junit | 1.7.0, 1.3.0 | Apache-2.0 | test | versions yes; licence from general knowledge |
| Kotest property | 6.3.0 | Apache-2.0 | test, from M1 | yes |
| Jazzer | to pin at M2 | Apache-2.0 | test, host only | licence yes, version not read |
| androidx.benchmark | 1.5.0 | Apache-2.0 | test, M5 | version yes; licence from general knowledge |
| Licensee Gradle plugin | to pin at M1 | Apache-2.0 | build | licence yes, version not confirmed |
| EJML | 0.46.1 | Apache-2.0 | fallback only | yes |

Rules: no dependency outside this table without updating it; no Google Play Services, Firebase,
analytics or ads; Licensee enforces an allow-list from M1; a `NOTICE` file and an in-app licence
screen carry the Apache-2.0 attributions. Rows marked "general knowledge" must be confirmed from each
artifact's POM when the build first resolves them, which Licensee does mechanically.

## 12. Risks

| Risk | Likelihood | Effect | Mitigation |
|---|---|---|---|
| Manifold does not build or misbehaves under NDK r30 on arm64 | low to medium | blocks M0 | First M0 task is a build spike. Fallbacks in order: an earlier Manifold tag; manifold-rust (needs owner approval to add the Rust Android target); pure Kotlin for primitives only |
| AGP 9.5.3, Kotlin 2.5.0 and JDK 25.0.5.1 do not work together | medium | hours lost | Run Gradle with JDK 21 or 17 from `~/.jdks` through `org.gradle.java.home` or a daemon toolchain; drop Kotlin to AGP's default version |
| `compileSdk` 37 does not resolve to the `android-37.0` directory | medium | minutes | Use `compileSdk` 36, which is installed and within AGP's range |
| `/home` fills up during dependency download (16 GB free, `~/.gradle` is there) | medium | build fails, other work on the machine suffers | Set `GRADLE_USER_HOME` to a directory on `/data` for this project; keep the project and build outputs on `/data` |
| Face ids do not survive Manifold operations as needed | medium | sketch-on-face and dress-up weaken | Spike at the start of M3; geometric re-identification fallback; datum planes always work |
| Mesh kernel ceiling: users want real fillets and STEP | high over time | product limit | Stated limits in the UI; M6 gate for a BREP side kernel |
| Hand-written solver is unstable on hard sketches | medium | poor sketch feel | Large test set; damping and step control; EJML fallback; keep stored solved coordinates so a failed solve never corrupts geometry |
| Shared format reconciliation changes v2 | high | rework in the model layer | v2 lives behind one mapping layer; nothing above it sees JSON |
| Sphere definition unresolved across tracks | high until decided | conformance cannot be written | `SHARED.md` A1; M0 uses the proposed UV sphere and marks those fixtures provisional |
| Float32 rendering of large coordinates | low | visual jitter | Render relative to the model centre |
| Touch UX for sketching is poor on a phone | medium | adoption | Loupe, snapping, keypad-first dimensions; hands-on review gate at the end of M2 |
| F-Droid requirements (six months public development, source builds of native code) | certain for the first, low for the second | delays listing, not the app | Plan for a self-hosted repository first; no prebuilt binaries in the tree |
| Single ABI | low | no emulator | Add `x86_64` when needed; costs build time only |

## 13. M0 in detail

Purpose: prove the whole chain on the real phone with the least code.

### Pins

| Item | Value | Why |
|---|---|---|
| Gradle wrapper | 9.8.1 | Already in `~/.gradle/wrapper/dists`, so no download; meets AGP 9.5's minimum of 9.6.0; runs on JDK 25. Move to 9.9.x later |
| AGP | 9.5.3 | Latest stable; supports API 37 |
| Kotlin and compose compiler plugin | 2.5.0 | Latest stable; fall back to AGP's default if they clash |
| compileSdk / targetSdk | 37, fallback 36 | Matches the phone |
| minSdk | 29 | Open question 3 |
| ndkVersion | 30.0.16248370 | Installed; AGP's default 28.2 is not |
| CMake | 4.1.2 from the SDK | Bundles ninja |
| ABI | arm64-v8a | The phone |
| Namespace and application id | to be chosen by the owner | Open question 2 |

Build configuration notes: AGP 9 has built-in Kotlin, so `org.jetbrains.kotlin.android` is not
applied; the compose and serialization Kotlin plugins are. Versions live in
`gradle/libs.versions.toml`. Manifold's source is placed under `native/third_party/manifold` at tag
v4.0.0 (commit `2800e3b453e4c16b4c28530d8cdaa6451d423369`) by a fetch script that checks the commit,
and is added with `add_subdirectory`; nothing is downloaded during the CMake run.

### Steps

1. Spike: configure and build Manifold plus an empty JNI function for the host with system CMake and
   for arm64 with the NDK toolchain file. Record library size. Stop and choose a fallback if this
   cannot be made to work in a day.
2. `core`: v1 model, parser, validator, tessellators (box, cylinder, UV sphere, extrude with ear
   clipping and winding normalisation, transform), mesh checks, STL writer.
3. `kernel-jni` and `native`: `fromMesh`, `union`, `subtract`, `intersect`, `toMesh`, `close`,
   `volume`.
4. Evaluator: in-order pass with the hash cache.
5. `render` and `app`: one screen with the GL view, a sample picker, open file, export STL, and an
   error banner.
6. Tests as in the M0 acceptance criteria; then the device run.

### Commands (for the build wave; none were run)

```
export GRADLE_USER_HOME=...   # optional: a folder on a disk with room
cd cad-kotlin
gradle wrapper --gradle-version 9.8.1
./gradlew test
./gradlew :app:assembleDebug
./gradlew :app:connectedDebugAndroidTest      # needs the phone
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

A fresh `GRADLE_USER_HOME` means the 9.8.1 distribution is downloaded once to `/data`; pointing
it at the existing `~/.gradle` avoids that download but puts dependency caches on the full disk.

### What the M0 build found

- Manifold v4.0.0 builds unmodified with NDK r30 for arm64. The stripped library is about 0.4 MB, with LOAD
  segments aligned to 0x4000.
- AGP 9.5.3 requires Gradle 9.6.0 or newer (its release notes), so the 9.8.1 wrapper stands.
- `compileSdk` is 37.2, not 37.0: the Compose BOM 2026.12.00 refuses to compile against less than 37.1.
  `targetSdk` stays 37.
- Gradle must run on a full JDK (17 or newer; built with 21).
- Application id: `bar.verdantbloom.cad`, chosen by the owner. Code packages stay `bar.verdantbloom.pocketcad`.

Differences from sections 3 and 5:

- Meshes cross JNI as Java arrays in one call per mesh, not as direct buffers. Measure before changing it.
- Native errors are thrown as `KernelException` by the JNI layer instead of being returned as status codes.
- Face ids and tags are not produced yet; nothing uses them before M3.
- Cancelling works between features only, not inside a Manifold operation.
- The fixture runner is its own module, `conformance`, so host and device tests share it.

### What the M1 build found

Not built yet from the M1 row: edge lines, standard views, selecting by tapping the solid, 4x MSAA, a manual
checklist, and Licensee.

- Suppressing is left out: format version 1 has no field for it, and one of our own would make other apps show a
  different solid. "Show as the result" sets `root` to an earlier feature, which covers looking at a part half built.
- Version 1 has no empty document, so a new part starts with a box and the last feature cannot be deleted.
- Edits work on the document's JSON and go through the same reader as a file. So unknown fields stay, numbers that
  were not edited keep the way they were written, and there is one set of rules.
- A change that would make the document invalid is refused with the reason. A number is refused while it is typed, and
  the model keeps its last one. Only computing the solid can fail afterwards, as when everything is cut away; the
  message then sits at the feature where the solid was lost.
- Choosing a later feature as an input moves it, and what it is built from, up the list.
- The panel has a fixed place below the 3D view, or beside it from 600 dp of width, instead of a sliding sheet that can
  cover the solid. Numbers use the system's number keyboard, with buttons for one step less or more.
- The random editing tests use the standard library's random numbers with a fixed seed; Kotest was not needed.

### What the first M2 round found

Built: sketches on XY, XZ and YZ with an offset, all entities and constraints of the shared format, the solver, pad,
pocket, and reading and writing version 2. Not built yet from the M2 row: revolve, groove, and planes other than these.

- The solver is Levenberg-Marquardt with analytic derivatives, in plain Kotlin without a library. Dragging in a test
  sketch with 119 constraints and 122 unknowns takes 7 to 9 ms per step on the build machine; not measured on a phone.
- A pocket is not a feature of the format. It is written as a pad and a subtract, in one step for undo. The cutter
  sticks out 1 mm where it starts, so that no skin is left.
- A new sketch starts with a fixed point at the origin, as an ordinary point with a `fix` constraint.
- Drawing across or straight up adds the matching constraint. Other snaps only join points or use the grid.
- A change that cannot be solved is refused as a whole, with the constraints in the way. One that only repeats others is
  accepted and marked.
- A sketch with a constraint type this version does not know is kept as it is and cannot be edited until that constraint
  is deleted.
- An open sketch, its tool and a curve in progress are part of the autosave. The undo history is not, as before.

### What the round and bevel work found

Built ahead of the rest of M4: fillet and chamfer of a sketch corner, and `round` and `bevel` (capability `rims`) on
the outlines of box, cylinder, extrude and pad, as the shared format defines them.

- A round or bevel is computed from the numbers of its prism, not with the kernel: sections of the outline, joined by
  flat faces. Manifold takes the resulting meshes of all shared fixtures, by themselves and in booleans.
- Each end face is triangulated by itself, because triangles that suit the outline at one end can overlap at the other.
- The app inserts the step directly after the pad, and everything that used the pad then uses the step. For a pocket or
  boss it finds out which end is the opening, floor or foot by testing points of the other solid beside the outline.
- A new step starts with the first of 1, 0.5, 0.2 and 0.1 mm that fits, a corner with the first of 5, 2, 1, 0.5, 0.2
  and 0.1 mm. Both have 8 steps for a quarter circle.
- Deleting a round or bevel gives its users the solid it was made from.
- In the 3D view, only edges that the solid does not hide can be tapped. The list has all of them.
- Changing the size of a rounded corner in a sketch that is not fully constrained can also move its lines a little,
  because the solver spreads the change over everything that is free.

### Out of M0

Editing, saving, feature tree, edges, selection, sketches, v2.

## 14. Open questions

For the owner:

1. App licence: Apache-2.0 (matches Manifold, simplest) or GPL-3 (would allow reusing SolveSpace or
   Dune 3D code later, and binds forks)?
2. Application id and display name. F-Droid advises an id under a domain the developer owns.
3. minSdk: 29 proposed. Lower reaches more devices but only the Pixel is tested.
4. May the build wave install things: nothing is needed for the chosen path, but the manifold-rust
   fallback needs `rustup target add aarch64-linux-android`.
5. Is an emulator image wanted for CI-style runs without the phone (adds the `x86_64` ABI and a system
   image download)?
6. Is Google Play a target as well as F-Droid? It adds signing and policy work but no code.
7. Is STEP a must-have? If yes, M6 moves earlier and the licence question (LGPL-2.1 for OpenCascade)
   has to be settled first.
8. Where should Gradle caches live, given `/home` is 95% full?

For cross-track reconciliation (details in `SHARED.md`):

9. Sphere tessellation.
10. Unknown-field preservation and the write-lowest-version rule.
11. Expression syntax, sketch storage with solved coordinates, face tags.
12. Whether all cad tracks standardise on Manifold.

Technical, to be settled by spikes:

13. Manifold on NDK r30 and its binary size.
14. Face id behaviour through booleans.
15. `GLSurfaceView` under Compose bottom sheets versus `AndroidExternalSurface`.
