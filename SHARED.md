> **Superseded.** This is the track's original proposal, kept for the record.
> The settled format is [../SPEC.md](https://github.com/verdantbloom/pocketcad/blob/main/SPEC.md).

# cad-kotlin: requests to the shared document format

For reconciliation across the eight tracks. Based on the seed `../SPEC.md` (v1). Section A lists gaps
in the seed that block conformance today. Section B proposes format v2, which keeps every v1 document
valid. Section C lists what this track can offer the others.

Naming note: the seed calls the Kotlin app `android/`; this track's folder is `cad-kotlin/`.

## A. Clarifications needed in v1 (no format change)

These matter before any fixture can have an expected value.

### A1. Sphere tessellation is undefined (blocking)

The seed defines the cylinder exactly but gives the sphere only `r` and `segments`. Expected volumes
must be "derived analytically", yet a faceted sphere's volume depends on the tessellation, and at 24
segments the gap to `4/3·π·r³` is far larger than the 1e-3 tolerance. Kernel defaults differ too:
Manifold's sphere is a subdivided octahedron and rounds `segments` up to a multiple of four
(`include/manifold/common.h`, v4.0.0), so tracks using different kernels will disagree.

Proposal: a UV sphere, defined exactly.

- `S = segments`, `R = max(2, ceil(S / 2))` rings.
- Poles at `(0, 0, r)` and `(0, 0, -r)`.
- Ring `j` (1..R-1), vertex `k` (0..S-1): polar angle `φ = 180·j/R`, azimuth `θ = 360·k/S`,
  position `(r·sinφ·cosθ, r·sinφ·sinθ, r·cosφ)`.
- Side quads between rings are planar trapezoids, so their triangulation does not affect volume.
- Analytic volume, with `ρ_j = r·sin(π·j/R)`, `z_j = r·cos(π·j/R)`, `A = (S/2)·sin(2π/S)`:
  `V = A · Σ_{j=0}^{R-1} (z_j − z_{j+1})/3 · (ρ_j² + ρ_j·ρ_{j+1} + ρ_{j+1}²)`.
- Bounding box: x and y extents follow from the ring vertices (not always ±r), z is ±r.

Any other exact definition is fine for this track as long as it is written down. A subdivided
octahedron would suit Manifold-based tracks but ties `segments` to multiples of four.

### A2. Cylinder

- Expected volume is the prism's, `(S/2)·sin(2π/S)·r²·h`, not `π·r²·h`. Please state it.
- State that the bounding box follows the vertices (for odd `S` the x extent is not symmetric).

### A3. Rotation order

"Rotate about X, then Y, then Z, then translate" should say the axes are the fixed world axes, so that
the matrix is `T · Rz · Ry · Rx` applied to column vectors. Intrinsic and extrinsic readings give
different results.

### A4. What "closed" is measured on

The directed-edge test only works on an indexed mesh. Manifold-style kernels emit meshes where two
solids touching along an edge keep separate vertex indices at the same position; welding by position
(as any STL reader must) turns that into a non-manifold edge. Please state that conformance runs on
the core's indexed mesh before export, and that fixtures avoid solids that touch only along an edge or
at a vertex, or define the expected outcome.

### A5. Degenerate and edge cases

Please define the result or the error for each:

- A boolean whose result is empty (subtracting a larger solid). Proposal: allowed for intermediate
  features; an empty `root` is a readable error.
- Coplanar faces in booleans (two boxes sharing a face). Proposal: allowed, result must still pass.
- `extrude` polygon that self-intersects, repeats a point, or has zero area. Proposal: readable error.
  The seed says "simple" but does not list this under rejections.
- `union`, `intersect` with one input, `subtract` with only a base. Proposal: allowed, identity.
- `inputs` listing the same id twice. Proposal: allowed.
- A document with no features, or a `root` that names no feature. Proposal: readable error.
- Upper bounds: propose `segments ≤ 1024` and a documented maximum feature count, so a hostile file
  cannot exhaust a phone.
- Features not reachable from `root`: evaluated or skipped? Proposal: validated, not evaluated.

### A6. JSON details

- Encoding UTF-8, no byte order mark. Numbers are JSON numbers; reject `NaN` and `Infinity` tokens.
- `id`: propose `[A-Za-z0-9_.-]{1,64}`. Any string works for this track, but a rule is needed.
- Unknown top-level or feature fields in a v1 file: propose "ignore but preserve on save". See B2.
- A reader meeting `version` greater than it supports must stop with a readable error naming both
  versions.

### A7. Binary STL

- Header content: propose the ASCII text `pocketcad` then zero padding; it must not start with `solid`.
- Normals: computed from the vertices, or zero? Proposal: computed, unit length.
- Float rounding makes byte-identical output across tracks unrealistic; conformance should compare
  triangle count, volume and bounding box of the STL, not bytes.

### A8. Fixtures

- Location and schema of `fixtures/` are not defined. Proposal: `fixtures/<name>.json` (the document)
  and `fixtures/<name>.expected.json` with `{ "volume": n, "bbox": [[x,y,z],[x,y,z]], "error": false }`
  or `{ "error": true }` for documents that must be rejected.
- "Within 1e-3 relative" for the bounding box needs a definition when a coordinate is 0. Proposal:
  each of the six numbers within `1e-3 · max(diagonal length, 1e-9)`.

## B. Proposed format v2

Principle: v1 is a strict subset. A v2 reader opens every v1 file unchanged. A writer emits
`"version": 1` whenever the document uses only v1 features and fields, so files flow back to v1-only
apps for as long as possible.

### B1. Top level

```
{ "format": "pocketcad", "version": 2, "name": "...",
  "units": "mm",
  "params": [ { "name": "wall", "expr": "2.4", "comment": "..." } ],
  "features": [ ... ],
  "root": "<feature id>",
  "roots": [ "<feature id>", ... ],
  "requires": [ "sketch", "expr" ],
  "extras": { } }
```

- `units` is fixed to `"mm"` in v2 and exists so a later version can vary it.
- `params`: ordered named values; each `expr` may use earlier params only. Same no-cycles rule as
  features.
- `roots` is optional and lists several result bodies; `root` stays required and must equal
  `roots[0]` when both are present.
- `requires` lists capability names the file needs. A reader lacking one stops with a readable error
  that names it. Proposed names: `expr`, `sketch`, `revolve`, `pattern`, `refs`, `dressup`, `sweep`,
  `import`.
- `extras`: free-form object for app-specific data (camera, colours, UI state). Readers must preserve
  the `extras` of other apps. Key by app: `extras["cad-kotlin"]`.

### B2. Rules for all features

- Optional fields on every feature: `label` (display name), `suppressed` (boolean; a suppressed
  feature evaluates to its first input, or to nothing if it has none), `extras`.
- Unknown fields are preserved on load and save. Unknown feature `type` remains an error.
- Any numeric field may be a JSON number or a string holding an expression: `"h": "wall * 2"`. A
  document using this lists `expr` in `requires`.
- Expression language, kept small so four languages can implement it identically: decimal numbers,
  `+ - * /`, unary minus, parentheses, `^` for power, param names, and the functions `sin cos tan asin
  acos atan atan2 sqrt abs min max floor ceil round`, constant `pi`. Angles in degrees. No units in
  expressions in v2: lengths are mm and angles are degrees by field. IEEE double evaluation.
  A shared fixture set of expressions with expected values is needed.

### B3. New feature types

Ordered by how soon this track needs them.

| type | fields | notes |
|---|---|---|
| cone | r1, r2, h, segments | frustum; r2 may be 0; same vertex rule as cylinder |
| torus | R, r, segments, tube_segments | centred on the origin, axis Z |
| scale / mirror | add `scale [x,y,z]` and `mirror [nx,ny,nz]` to `transform`, both optional | applied before rotate; negative determinant flips winding |
| plane | origin [x,y,z], normal [x,y,z], x_dir [x,y,z]; or `on: <ref>` | datum plane for sketches |
| sketch | plane (id of a plane feature, or "XY", "XZ", "YZ"), entities, constraints | see B4 |
| pad | sketch, h, direction ("up", "down", "both"), taper (degrees, optional) | extrude of sketch profiles; inner loops become holes |
| pocket | input, sketch, h or "through" | pad then subtract |
| revolve | sketch, axis (sketch line id or "x", "y"), angle, segments | |
| groove | input, sketch, axis, angle, segments | revolve then subtract |
| hole | input, at [[x,y], ...] on a plane, d, depth or "through", optional counterbore {d, depth} and countersink {d, angle}, segments | |
| pattern_linear | input, direction [x,y,z], spacing, count | union of copies |
| pattern_polar | input, axis_origin, axis_dir, count, angle | |
| mirror_body | input, plane, keep_original | |
| hull | inputs | convex hull |
| offset2d / shell / chamfer / fillet / loft / sweep / text / import_mesh | to be specified when a track implements them | must be in `requires` |

`extrude` from v1 stays as is. `pad` differs by taking a sketch.

### B4. Sketch

```
{ "id": "s1", "type": "sketch", "plane": "XY",
  "entities": [
    { "id": "p1", "kind": "point",  "x": 0, "y": 0 },
    { "id": "l1", "kind": "line",   "a": "p1", "b": "p2", "construction": false },
    { "id": "c1", "kind": "circle", "center": "p3", "r": 5 },
    { "id": "a1", "kind": "arc",    "center": "p4", "start": "p5", "end": "p6" } ],
  "constraints": [
    { "id": "k1", "kind": "distance", "of": ["p1", "p2"], "value": "wall * 4" },
    { "id": "k2", "kind": "horizontal", "of": ["l1"] } ],
  "segments": 48 }
```

- Coordinates stored in the file are the solved positions. A reader without a solver can still
  evaluate the sketch from the stored coordinates; a reader with a solver re-solves after an edit.
  This is the key interop rule: solvers will differ between tracks, stored geometry will not.
- Arcs run counter-clockwise from `start` to `end`.
- Constraint kinds proposed: coincident, point_on, horizontal, vertical, parallel, perpendicular,
  tangent, equal, symmetric, midpoint, fix, distance, distance_x, distance_y, radius, diameter, angle.
  Each dimensional constraint may have `"driving": false`.
- Profile rule: closed loops of non-construction entities; even-odd nesting gives holes.
- Curve tessellation: `segments` per full circle, arcs get `ceil(segments · sweep / 360)` pieces,
  vertex positions exact on the curve. Needed so fixtures with arcs have analytic volumes.

### B5. References to faces and edges

Needed for "sketch on this face" and for dress-up features. Proposal:

```
{ "feature": "<id>", "face": "<tag>" }
```

Tags are assigned by the feature that creates the face and are part of the format: box `x-`, `x+`,
`y-`, `y+`, `z-`, `z+`; cylinder and cone `side`, `bottom`, `top`; extrude and pad `start`, `end`,
`side:<entity id or edge index>`; revolve `side:<entity>`, `start`, `end`. A boolean keeps the tags of
its inputs. An edge is the pair of face references it lies between. A reference that no longer
resolves is a readable, recoverable error on that feature, not a failed load.

This avoids index-based naming and so sidesteps most of the topological naming problem, at the price
that a face split in two by a boolean is one reference with two regions. Mesh-kernel tracks need the
kernel to carry face provenance (Manifold does through `faceID` and `originalID`); this needs to be
confirmed in every track before the scheme is adopted.

### B6. Conformance additions

- Keep the v1 rule (closed, volume, bounding box within 1e-3).
- Add expected `error` fixtures for every rejection rule.
- Add `expected.surface_area` as optional.
- Add a round-trip rule: load then save reproduces the same JSON value tree (key order and number
  formatting excluded), including unknown fields and other apps' `extras`.
- For sketches: fixtures store solved coordinates; a solver-equipped app must report zero degrees of
  freedom and residual below 1e-9 mm for fixtures marked fully constrained, without moving any point
  by more than 1e-6 mm.

## C. What this track can offer

- A pure-Kotlin fixture generator and checker (indexed-mesh closedness, signed volume, bounding box)
  runnable on any JVM, usable as one independent implementation when cross-checking fixtures.
- The sphere and expression definitions above, written as executable reference code once agreed.
- Manifold is available to the node track (npm `manifold-3d`), the rust track (manifold-rust or
  manifold-csg) and the swift track (an external Swift package is listed in Manifold's README; not
  checked). If all four cad tracks use it, boolean results will agree far below the tolerance. That is
  convenient but makes the conformance suite less independent; expected values must still come from
  formulae.

## D. Decisions requested from the owner or the reconciliation pass

1. Sphere definition (A1).
2. Accept "unknown fields are preserved" (A6, B2).
3. Accept the write-lowest-version rule (B).
4. Expression syntax as strings in numeric fields (B2), versus a separate `{"expr": "..."}` object.
5. Stored solved coordinates in sketches (B4).
6. Face tag vocabulary (B5).
7. Fixture file layout (A8).
