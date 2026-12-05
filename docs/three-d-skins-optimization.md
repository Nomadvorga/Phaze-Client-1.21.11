# 3D Skins: indexed mesh replay and external comparisons

Phaze independently constructs the default shell and texel walls observed from
3D Skin Layers 1.11.4 for Minecraft 1.21.11. The reference boundary and provenance
are documented in [three-d-skins-clean-room.md](three-d-skins-clean-room.md).
The external mod and its libraries are local test inputs, never release content.
No additional module settings are introduced.

## Rendering and cache behavior

Each immutable mesh stores distinct positions, position indices, per-corner UVs
and per-quad normal modes. Replay transforms each distinct position once and
transforms the six axis normals once for each mode. Texel walls preserve raw
normal-matrix output; shell planes use vanilla normalized normals. Primitive
arrays retain the observed face order, including coincident seam faces whose
order changes depth-test and blending results.

A leased thread-local scratch pool removes scratch allocation after warmup and
supports nested synchronous consumers. Deferred commands retain shared meshes
and snapshots of six part poses. They do not stage complete transformed vertex
arrays and do not consult mutable model/state/cache data during replay.

Ordinary player overlays and first-person sleeves use the native entity
translucent layer, preserving partial-alpha blending. Ghosts and outlines use
their native entity layers. Skull submissions retain the caller's render layer.
Native renderers own texture binding, sorting and framebuffer selection.

Skin sources retain 4,096 alpha classes: zero, partial (1–254), opaque (255).
RGB and alpha changes within the partial class reuse topology; transitions
between classes invalidate it. Equal sources share geometry across identifiers.
Depth changes modify pose scales without rebaking. Sources and resource-miss
retries each have a separate 4,096-entry bound. Immutable mesh storage has an
LRU bound of 512 shapes and 96 MiB of primitive arrays. This excludes Java object
overhead and meshes retained by pending commands. Dynamic textures are inspected
before the retry gate so an image arriving after a miss becomes available.

## Verification

Run Gradle, client/GPU tests and benchmarks sequentially. Do not clean the build
directory between paired observations.

```powershell
.\gradlew.bat -PskinLayersOnly '-PportCompatMods=.codex_tmp/skinlayers-reference' runSkinLayersSmoke
.\gradlew.bat -PskinLayersOnly -PskinLayersRuntime runSkinLayersSmoke
.\gradlew.bat verifyThreeDSkinsGeometry verifyModuleRenderParity verifyMixinTargets
.\gradlew.bat -PhotbarSelectionOnly runHotbarSelectionSmoke
.\gradlew.bat -I scripts/three-d-skins-benchmark.gradle -PskinsBenchWarmups=50 -PskinsBenchRounds=11 -PskinsBenchFrames=5 benchmarkThreeDSkinsCpu
node scripts/summarize-skin-layers.mjs
```

The reference run checks five public API shapes, 21 alpha/edge patterns and both
pivots, then observes wide/slim player meshes, first-person and skull transforms
with four colored synthetic skins. Runtime captures use a distinct synthetic
profile for each skin and arm width, avoiding stale profile-keyed head caches.
All ten item contexts are checked with and without a team outline. Placed heads
cover floor/four walls, yaw 0/45/170 and integer block offsets 0/13/14/15/28.
Player checks cover ten poses, the LOD boundary 13.9/14/14.1 and distance 28,
individual skin toggles, spectator, invisibility and glow. Nonempty head fixtures
must emit additional 3D walls through the actual item/block entry points.
The Phaze-only run executes vanilla model,
model-part and custom command renderers at actual player/arm/head entry points.
It compares positions, UVs, normals, vertex color, light, overlay, pipeline
coverage and GPU images. Vertex positions use a tolerance of one millionth of
a block; other numeric attributes are exact, with signed zero treated equally.
Saved reference observations must have the same
scenario set as the current fixture.

GPU comparisons use four views, native layers, a depth-backed framebuffer and
the same camera for both paths. A per-channel difference above one fails; maximum
observed difference is also reported. Nonempty reference geometry must paint
the image, while intentionally empty visibility cases must stay empty. Raw
observations, difference images and machine-readable summaries are written to
`build/reports/skin-layers`.

The final paired run on 2026-12-05 passed all 210 public API cases, 576 part
views (neutral and rotated) and 1,120 runtime scenarios / 4,480 runtime views.
Both GPU reports have zero differing channels and maximum difference zero.
These results cover the synthetic fixture matrix, not every possible skin or
renderer combination. Player LOD includes distance 14; placed-head LOD uses a
strict block-position distance below 14. Head transforms retain three distinct
translations around scaling: combining them caused observable float-rounding
differences at rotated edges.

Final logs: `build/reports/port-v1.2/skinlayers-reference-final.log` and
`skinlayers-runtime-final.log`. `scripts/summarize-skin-layers.mjs` writes
`build/reports/skin-layers/comparison-summary.json`.

Frozen fingerprints preserve the historical Phaze voxelizer under `src/test`.
Native-buffer checks cover old/current geometry, mirrored/nonuniform matrices,
raw/normalized normals, colors, light and overlay. They compare consumed vertex
attributes byte for byte, excluding only unused native padding. Those internal
comparisons complement the external reference and cannot establish external
equivalence by themselves.

## CPU and allocation measurements

Two comparisons have different purposes:

* `SkinLayersExternalCpu` invokes the reference's public `Mesh.render` through a
  bound method handle and compares native-buffer replay with Phaze for 1, 32 and
  128 copies of six prebuilt parts. It excludes model posing, queue allocation,
  texture loading, geometry construction and GPU submission.
* `ThreeDSkinsCpuBenchmark` compares the previous Phaze packed loop with indexed
  replay, both with current reference geometry and with each release's own
  geometry. It includes six pose snapshots and deferred queue replay.

Both reuse native buffer capacity, consume output sizes, alternate paired order
and report median elapsed CPU time and thread-allocated Java bytes. Pixel
readbacks and GPU synchronization stay outside sample windows. The external
fixture uses seven paired samples after five warmups. The standalone fixture
defaults to seven paired samples after five warmups, two submissions per sample.
The final standalone run used 50 warmup samples, 11 paired measured samples and
five submissions per sample, as in the command above. The earlier default run
is preserved separately because short fixtures showed substantial warmup variance.

These are CPU replay measurements, not complete game-frame or crowd FPS
measurements. Tiny dense shells can have little position reuse; speedups must
be reported per fixture. Native vertex upload and GPU cost remain present.
Shader packs, external renderer mods and complete live crowd scenes require
separate validation.

The final external replay measurement used Java 21.0.11 on Windows amd64,
an i5-12400F and RTX 3060. Times below are median CPU milliseconds for 128
copies, each replaying six parts into a native buffer. Four reference patterns
are opaque, checkerboard, opaque patches and mixed alpha, respectively.

| Skin | Arms | Vertices | Reference, ms | Phaze, ms | Reference / Phaze |
| --- | --- | ---: | ---: | ---: | ---: |
| Opaque | Wide | 18,432 | 0.9920 | 0.7443 | 1.33 |
| Opaque | Slim | 18,432 | 0.3361 | 0.6263 | 0.54 |
| Checkerboard | Wide | 1,427,456 | 28.0037 | 13.4020 | 2.09 |
| Checkerboard | Slim | 1,366,016 | 43.9452 | 14.4984 | 3.03 |
| Opaque patches | Wide | 825,344 | 20.0031 | 8.2756 | 2.42 |
| Opaque patches | Slim | 795,648 | 18.9335 | 6.8378 | 2.77 |
| Mixed alpha | Wide | 857,088 | 21.7484 | 7.7953 | 2.79 |
| Mixed alpha | Slim | 822,784 | 19.9825 | 7.6605 | 2.61 |

At 128 copies, Java replay allocation was 18,584–18,648 bytes for the warmed
reference path and 152–216 bytes for Phaze; the early opaque-wide sample was
43,224 bytes. Native vertex counts and upload bytes are unchanged between
paired paths. The opaque-slim case regressed by 0.2902 ms; one checkerboard-wide
copy also regressed (0.2035 to 0.3659 ms). The indexed path therefore does not
improve every fixture. Raw `EXTERNAL_CPU` rows in the reference log preserve
all 1/32/128-copy measurements, including regressions.

The final standalone comparison includes six copied poses and one custom queue
command per copy on both paths. The `same-reference-geometry` group holds
topology fixed, isolating indexed replay from the previous packed loop. At 128
copies it measured:

| Fixture | Vertices on both paths | Packed, ms | Indexed, ms | Java bytes, packed → indexed |
| --- | ---: | ---: | ---: | ---: |
| Opaque wide | 18,432 | 0.1496 | 0.1381 | 276,696 → 153,816 |
| Checkerboard slim | 1,366,016 | 8.9820 | 8.3179 | 276,696 → 153,816 |
| Opaque patches wide | 825,344 | 5.3870 | 5.2293 | 276,696 → 153,816 |

The one-copy checkerboard-slim case regressed from 0.0516 to 0.1105 ms.
The 32-copy cases improved from 0.0931/2.6195/1.2257 to
0.0837/2.3214/1.0912 ms. These values and the external replay table have
different JVM/queue costs and must not be substituted for one another.

The `previous-release-to-current` group combines the historical geometry with
the packed loop and current geometry with indexed replay, while retaining the
same six-pose/queue boundary. For 128 copies it measured 8.8311→0.1357 ms for
opaque wide, 13.2614→7.7236 ms for checkerboard slim and 8.2443→4.9335 ms for
opaque patches wide. Vertex counts changed from 1,359,872→18,432,
2,007,040→1,366,016 and 1,230,848→825,344 respectively. The large opaque gain
comes primarily from the new reference topology, whose opaque surface has no
internal texel walls. This group is not a full historical-client frame replay.

Both standalone groups still allocate roughly 154 KB for 128 deferred copies,
mostly poses/commands; near-zero external replay allocation does not apply to
production submission. Raw results: `build/reports/port-v1.2/skinlayers-cpu-steady-final.log`.
The earlier default run remains in `skinlayers-cpu-final.log`.
