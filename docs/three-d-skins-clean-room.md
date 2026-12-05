# 3D Skin Layers reference boundary

The requested target is the default behavior of **3D Skin Layers 1.11.4** for
Fabric / Minecraft 1.21.11, Modrinth version `DsBJ7HB2`, published 2026-10-18.

- Project: https://modrinth.com/mod/3dskinlayers
- Version: https://modrinth.com/mod/3dskinlayers/version/DsBJ7HB2
- Reference SHA-512:
  `b98c21bb429092aac3c4c583478662a5089e58812c3b65a4a031bce179d226c52c4550f003ef99b029eb8e7c37602e255400296cbf0e31f47f67139d2eb53f23`

The reference JAR is a local, ignored test input. It is never included in Phaze,
its resources or its dependencies. No reference source, decompiled method bodies
or implementation bytecode is used. Public API signatures (`javap -public`),
published descriptions, runtime configuration, emitted vertices and rendered
images are the observation boundary. Phaze's implementation is written locally.
Test observations are outputs of synthetic, locally generated skins.

The project description documents 3D second layers, transparency, head items,
vanilla skin customization toggles and a return to 2D beyond 12 blocks. It also
documents unsupported HD skins and corner joining of zigzag patterns. These
are requirements to verify, not proof that Phaze already matches them.

`SkinLayersReferenceClientTest` runs only when explicitly selected with
`-PskinLayersOnly`, using an isolated compatibility mod directory. It invokes
the public `MeshHelper`, `Mesh`, `Shape` and `OffsetProvider` interfaces through
reflection and saves black-box observations under the build reports directory.
It must not infer parity by comparing Phaze against another path using Phaze's
own geometry.

No additional user-facing module settings are added. Existing Phaze preferences
remain compatible; reference equivalence is assessed with default geometry and
visibility values, with any verified deviations stated explicitly.

## Observed behavior and independent implementation

The reference's generated runtime config sets LOD to **14**, despite the project
description's 12-block wording. Phaze now defaults to 14; existing saved distance
preferences still load. Its other existing preferences remain available.

Black-box probes established six texture-mapped shell planes plus exposed texel
walls, diagonal clipping where skin faces meet, and three alpha classes: zero,
partial (1–254), and opaque (255). Partial alpha values share topology. Wall
occlusion distinguishes opaque and partial pixels. The shell itself remains
texture mapped even for an empty image. Minecraft's own public Cuboid/Quad types
provide vanilla UV layout and winding; reference implementation code is not used.

Default head/body/limb, wide/slim, first-person and skull transforms were measured
by invoking the public OffsetProvider API and capturing its output matrices and
vertices. Voxel walls preserve the reference's unnormalized transformed normals;
shell planes use vanilla normalized normals. The existing Phaze depth control
adjusts these default scales without rebuilding topology.

The renderer stores each distinct point once and transforms it once per part.
Primitive index and UV arrays retain face order. A bounded thread-local scratch
pool supports nested synchronous consumers and removes per-part scratch allocation
after warmup. Source snapshots retain alpha classes in Java memory; geometry is
shared across equal sources, bounded by 512 entries / 96 MiB of primitive arrays.

The previous Phaze voxelizer and packed loop are frozen under `src/test` for
historical fingerprints and CPU comparisons. They are not the external reference.
`verifyThreeDSkinsGeometry` checks their frozen fingerprints and exact native
streams for both old and current geometry (only unused padding is excluded).

External tests run sequentially:

```powershell
.\gradlew.bat -PskinLayersOnly '-PportCompatMods=.codex_tmp/skinlayers-reference' runSkinLayersSmoke
.\gradlew.bat -PskinLayersOnly -PskinLayersRuntime runSkinLayersSmoke
```

The first run records public API output and real vanilla renderer submissions
with the reference loaded. The second loads Phaze alone and compares the actual
player/first-person/skull entry points against those saved synthetic observations.
Neither fixture is included in the normal client entrypoint list or release JAR.

The final 2026-12-05 observations passed 210 public API cases and 576 neutral /
rotated part views. Phaze alone then passed 1,120 runtime scenarios and 4,480
views with maximum channel difference zero. Runtime fixtures include wide/slim
players, first-person sleeves, all ten head-item contexts with/without outline,
floor/wall heads, yaw and LOD boundaries, skin toggles, spectator and visibility
states. Synthetic profiles are distinct per skin and arm width; nonempty heads
must emit 3D walls as a positive control. These are measured fixture results;
shader packs, external renderers and live crowd FPS remain outside this evidence.
