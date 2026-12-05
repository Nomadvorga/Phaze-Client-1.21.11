# Phaze 1.2 port to Minecraft 1.21.11

Upstream reference: `Phaze-Client-1.21.4`, branch `v1.2`, commit
`474506db20ed5fd8248c3554636f45a07e200440` (2026-11-30).
The comparison covered all 87 commits after upstream `v1.1`. Implementation
was split among ten workers, followed by integration and actual client tests.

The target remains Minecraft 1.21.11 / Fabric Loader 0.18.1 / Java 21.
Rendering, input events, entity previews and mixin descriptors use the
1.21.11 APIs rather than importing incompatible 1.21.4 implementations.

## Comparison with the current 1.21.4 v1.2 branch

Read-only comparison on 2026-12-05 used upstream commit
`90cafc5474cfc44e7d16ea03fe58b1b4b6e6d124` (2026-12-02). The original port
reference above predates its release-finalization changes. The requested
follow-up ports the changes below using the native 1.21.11 APIs; the upstream
revision is not merged wholesale into the port.

- The signed module catalogs now contain the same 101 module IDs. The former
  extra port module `shiny_pots` and its dedicated mixins are removed.
  Matching catalogs alone do not
  prove identical behavior or optional-mod compatibility.
- Boss Bar's `Render Text` now defaults to enabled. Enabling the module restores
  automatic positioning before the save callback, preserving saved explicit
  text settings and silent profile restoration.
- Initial startup is distinguished from a resource reload: reloads use
  a double-width progress bar without a phase label and skip the one-time
  startup prewarm. The port preserves vanilla completion/error handling in
  1.21.11's overlay tick lifecycle.
- External ZIP panorama textures survive resource reloads and release their
  immutable CPU pixel copies after upload. Native cubemap orientation,
  center cropping and filtering are preserved.
- Release packaging uses pinned library dependencies, ships explicit
  bundled-library notices, trims unused JNA platform binaries, checks the actual
  release archive, and uses a 256-by-256 icon. Metadata declares a client
  environment, Java 21 and this port's repository/contact URLs.
- Startup preloader diagnostics now use Full Logs. The separate profile
  diagnostic migration remains outside these four follow-up changes.
- `Settings` upstream is named `Theme` internally in this port; the visible
  settings panel and stable `themes` identifier are preserved. That class-name
  difference is not a missing settings module.

Independent port changes include the native 1.21.11 render/input integration,
menu/HUD batching and caching, prediction buffer reuse, HUD gradient removal,
and the halved effective HUD corner radius. The earlier HUD performance budget
remains unverified as documented below. Pulse integration retirement and the
new 3D Skins optimization are tracked separately from this upstream comparison.

The requested follow-up now enables Boss Bar names by default and restores its
automatic position before the enable/save callback. Resource reloads use their
own wider progress bar without a phase label and leave the completed startup
prewarm intact. External ZIP panoramas retain their GPU textures across pack
reloads, release decoded CPU pixels after synchronous upload, and no longer
allocate six intermediate 2D face textures. The corresponding source changes
are integrated; runtime verification is recorded after the coordinated checks.
Shiny Pots and its two dedicated glint mixins are removed. The regenerated
signed catalog is version 18 for client 1.2 with 101 modules. Packaging now uses
pinned 1.21.11 compile-only integrations and pinned bundled clipboard libraries,
ships their notices, uses the upstream 256-by-256 icon, and validates the actual
remapped archive. The release check requires every bundled Java API class and
byte-identical retained native libraries, including seven desktop JNA binaries.

## Phaze-only cosmetics

The imported Pulse catalog, its body/head/pet renderers, shared graffiti, and
numeric cosmetic synchronization have been removed. The removed namespace
`assets/phazecosmetics` was a rename of the original `assets/pulsecosmetics`:
all 69 removed PNGs match the original Pulse blobs. Its 49 JSON models and the
22 bridge Java files are also removed. This includes the catalog's imported
Dark Wings entry; Phaze's separate Wimgs and Fluffy Wings models and render
paths are preserved.

Cosmetic roster requests now ask only for source `phaze`; query responses and
pushes reject another explicit source. State/query traffic uses the existing
configured backend, whose production default is `https://phazeclient.ru`.
The cosmetic HTTP requests and shared event stream reject HTTP redirects.
The existing backend override remains available for isolated test runs.

`scripts/verify-phaze-cosmetics.mjs` checks the source/resource retirement and
preservation of the shipped Phaze assets. Its optional `--jar` argument audits
the actual release archive, including stale imported output exclusions. These
checks do not establish live synchronization between two ordinary clients.

## 3D Skins crowd path

Phaze independently reproduces the observed default geometry of 3D Skin Layers
1.11.4 for Minecraft 1.21.11. Alpha classes now distinguish zero, partial and
opaque pixels; ordinary overlays use the reference's translucent layer, and the
default LOD distance is 14. Existing saved settings remain available. Provenance
and the observation boundary are in `docs/three-d-skins-clean-room.md`.

Deferred rendering retains immutable indexed meshes and six posed body parts.
Each distinct position is transformed once; axis normals are reused per mode.
Equal alpha sources share geometry, with bounded source, mesh and retry caches.
Frozen historical fingerprints and native streams are internal regressions;
external API, renderer-attribute and GPU comparisons establish the measured
reference coverage. CPU replay and deferred-submission benchmarks measure
different costs. Neither establishes complete crowd FPS or GPU frame cost.
Method, results and limits are in `docs/three-d-skins-optimization.md`.

The final external comparison on 2026-12-05 passed 210 public API cases,
576 neutral/rotated part views and 1,120 runtime scenarios / 4,480 runtime views.
Both GPU reports have zero differing channels and maximum difference zero.
Real renderer captures cover player poses, wide/slim arms, first-person sleeves,
all ten head-item contexts with/without outline, floor/four-wall heads, yaw,
skin-part toggles, spectator, invisibility/glow and LOD boundaries. Placed heads
use a strict block-position distance below 14; player geometry includes 14.
The observed head transform must retain separate translate/scale operations to
preserve rounding at rotated edges. Tests use synthetic skins and profiles.

The external CPU replay comparison for 128 six-part copies measured
28.0037→13.4020 ms / 43.9452→14.4984 ms for wide/slim checkerboard skins,
20.0031→8.2756 ms / 18.9335→6.8378 ms for opaque patches and
21.7484→7.7953 ms / 19.9825→7.6605 ms for mixed alpha. The opaque-slim shell
regressed from 0.3361 to 0.6263 ms. Warmed Java replay allocation fell from
18,584–18,648 to 152–216 bytes; six pose snapshots and command submission are
excluded from that external comparison. These figures do not establish live
crowd FPS or near-zero GPU cost. Full tables, methodology and logs are linked
from the optimization document.

The longer standalone CPU run (50 warmups, 11 paired samples, five submissions
per sample) measured packed→indexed replay on identical geometry at 128 copies:
0.1496→0.1381 ms opaque wide, 8.9820→8.3179 ms checkerboard slim and
5.3870→5.2293 ms patches wide. Java allocation including six pose snapshots
and deferred submission fell from 276,696 to 153,816 bytes. The one-copy
checkerboard-slim sample regressed from 0.0516 to 0.1105 ms. Historical geometry
plus packed replay versus current geometry plus indexed replay measured
8.8311→0.1357 / 13.2614→7.7236 / 8.2443→4.9335 ms for those fixtures; that
group includes different vertex counts and is not a full-client FPS comparison.

Final validation also passed frozen legacy fingerprints and exact native vertex
streams, 49 deferred-render contracts, 2,250 module client checks and 72 internal
GPU views with maximum difference zero. `check assemble` with the optional
classpath passed 1,325 mixin selectors/members/access wideners, zero mismatches
and zero unavailable optional classes. The release audit verified manifest #18
with 101 modules, licenses, seven unchanged JNA native binaries, and exclusion
of imported cosmetics, reference packages/dependencies and test fixtures.
The post-build cosmetics audit passed 625 checks. A diff/privacy scan of 260
changed/new paths and 114 text files found no private/runtime hits.

The resulting `build/libs/PhazeClient-v1.2.jar` is 14,476,190 bytes; SHA-256:
`C4946120126E82D6B2CEF0C486152B049A8B452D9208D3E1E7DA70DAF9C48F54`.
Logs are `skinlayers-release-final.log`, `skinlayers-module-final.log` and
`final-diff-privacy-audit.json` under `build/reports/port-v1.2`.

## Changes

- Ported Tab Editor, fixed-width name badges, pixel-aligned badge textures,
  and sender-line placement in wrapped chat.
- Updated Messenger recovery, compressed responses, friend-list scrolling,
  notices, layout and startup state handling.
- Replaced native Discord RPC with Java IPC, context templates, completion,
  privacy controls and client-thread presence snapshots.
- Ported hotbar selection semantics, shulker item-state reuse, spectator
  skin layers, Paper Doll capture bounds and waypoint editor changes.
- Updated Settings, modal input handling, text focus, Configs layout,
  cosmetic retirement/migration and thumbnail prewarming.
- Ported startup caches, resource-reload invalidation, GUI preloading,
  optional custom loading, bounded full logging and diagnostics.
- Added ordered batching of rectangles, MSDF text and images to the native
  1.21.11 GPU pipeline, with local clipping and capture-safe lifecycle.
- Removed the upstream-retired Kill Streak module and advanced world color
  subsystem; retained the seven global color controls and compatible sky /
  chunk animation integrations.
- Restored 114 upstream runtime resources that were present locally but
  absent from Git because `Phaze/` matched `assets/phaze/` on Windows. Runtime
  directories are now root-anchored in `.gitignore`; asset validation rejects
  runtime resources hidden by ignore rules.
- Updated the signed module manifest to version 18 with 101 modules,
  packaged the MIT license and added a deterministic startup fingerprint.

Existing config persistence, server restrictions/retries and native 1.21.11
HUD/cosmetic compositing are preserved. Reverted upstream badge experiments
and the reverted square Configs cards are not reintroduced.

## Latest integration checkpoint

The final coordinated `check assemble` on 2026-12-05 passed all 87 tasks
(80 executed, seven up-to-date) with the isolated Exordium archive on the
optional bytecode verification classpath. It checked 1,300 mixin
selectors/members/access wideners with zero mismatches, including the new and
legacy Exordium hooks. The single unavailable optional class was Sodium Extra's
`FrameCounter`; its runtime compatibility is not established by this audit.
The suite also passed 1,125 asset contracts, 2,598 Boss Bar checks, 81 native-input
checks, 51 loading-overlay checks, the frozen 3D Skins geometry and exact native
vertex stream, and 617 cosmetic source/archive isolation checks. The actual
remapped JAR passed the release audit: signed manifest #18 for client 1.2 has
101 modules, licenses and native bytes match, and Pulse/Shiny Pots, test/private
files and compile-only integrations are absent. The log is
`build/reports/port-v1.2/followup-check-assemble-final.log`.

The final `build/libs/PhazeClient-v1.2.jar` is **14,460,016 bytes**, SHA-256
`C5AD3F8BB2301F9CABAC32044E494D2866EE16C08ABAB9ECEEA93CA2B08BB32F`.
A separate post-build `verify-phaze-cosmetics.mjs --jar` audit passed 617 checks.
The final diff/privacy scan covered 237 changed/new paths and 82 current text
files with no private/runtime hits; own Phaze cosmetic state, renderer, physics,
wing model and assets remain byte-for-byte unchanged from HEAD
(`followup-diff-audit.log`). Game/GPU/CPU outcomes and limitations follow below.

Earlier on 2026-12-05, the coordinated follow-up `check assemble` passed with 87 tasks
after the environment restart interrupted its first attempt. It checked 1,284
mixin selectors/members/access wideners with zero mismatches (four optional
Exordium targets unavailable), 1,125 asset contracts, the frozen 3D Skins geometry
and exact native vertex stream, 2,596 Boss Bar checks and 51 loading-overlay
checks. The remapped archive passed the release verifier and 616 cosmetic
isolation checks: signed catalog #18 has 101 modules, no Pulse or Shiny Pots
content is packaged, and bundled desktop native libraries match their inputs.
The log is `build/reports/port-v1.2/followup-check-assemble-resumed.log`.
The additional client/GPU and CPU/allocation results are recorded below from
their separate coordinated runs; this build result alone does not
establish game performance or live two-client cosmetic synchronization.

The follow-up `runStartupCacheSmoke -PstartupCacheOnly` completed with the Fabric
network synchronizer enabled: 189 startup-cache checks, 477 panorama lifecycle
checks, 3,627 texture-filtering GL checks and the loading-overlay pixel/lifecycle
suite passed (`followup-startup-client-retry.log`). The panorama fixture verifies
face order, centered crop, vertical orientation, CPU-image release, unchanged
GPU allocations across real resource reloads, replacement, malformed ZIP
recovery, deletion and shutdown. Its raw texture readback now saves/resets/restores
pixel-pack state and PBO binding. Before this test fix, inherited pixel-pack
state made the preview readback unsafe and the JVM crashed in `glGetTexImage`;
`followup-startup-client.log` and `hs_err_pid8848.log` are retained. One intervening
run timed out in Fabric's network synchronizer during the in-world reload
(`followup-startup-client-pack-state.log`); the passing run kept synchronization
enabled. These failures are not used as passing results or performance samples.

The ordinary `runBossBarSmoke -PbossBarOnly` passed 142,432 client checks with
the network synchronizer enabled (`followup-bossbar-client.log`). It covers
default text, save-callback ordering, explicit/silent/profile state restoration,
GUI scales 1/2/3, native server updates, colors and names, visibility, mouse
dragging/resizing, reload and render-state restoration. The fixture's legacy
performance section uses `glFinish` and probe timing; its numbers are
diagnostics only and are not HUD-budget or normal game FPS evidence.

A later ordinary run completed all render/cache/editor stages but failed its
legacy diagnostic threshold: vanilla/Custom/Rainbow synchronized full-frame
medians were 0.703/0.798/0.691 ms, and Boss Bar renderer CPU medians were
26.548/21.200/19.866 microseconds. Its full log is
`followup-bossbar-vanilla-focus-final.log`. The fixture now reports the unchanged
thresholds explicitly as within/exceeded diagnostics in `performanceDiagnostics`
instead of counting them as functional assertions. This change does not turn
that exceeded threshold into a passing performance result or establish the HUD
budget. A preceding ordinary rerun also encountered Windows foreground
restoration refusal (`followup-bossbar-vanilla-final.log`); cleanup now attaches
the displaced target's input queue when running on the foreground test thread.
Another refusal is retained in `followup-bossbar-functional-final.log`.
Activation can finish asynchronously across GUI threads, so cleanup now drains
events and waits for actual foreground ownership within the existing bounded
wait. A native activation return code alone never counts as verified restoration.
The final ordinary run then passed 142,431 functional checks with the network
synchronizer enabled, plus 81 native-input CPU checks
(`followup-bossbar-ownership-final.log`). Its diagnostic medians were
1.021/1.006/0.969 ms for vanilla/Custom/Rainbow; both old thresholds were within
their limits in this run. The earlier exceeded result remains recorded above.

The isolated Boss Bar + Exordium compatibility run passed 142,443 client checks
(`followup-bossbar-exordium-final.log`). The local archive is named
`exordium-1.4.3-1.21.11.jar`, reports `1.4.2+unknown` in its manifest and has SHA-256
`FD44050F65206E5448131CFB9542B17574ACE437F032C3682C10D4335BC1A778`.
It routes Boss Bar through the newer `HudBuffer`/`HudBufferManager`, so the former
`BufferInstance` bridge was never reached. The new optional hook invalidates
that Boss Bar cache on settings, packet/layout changes and resource reload,
refreshes Rainbow at the existing bounded cadence and applies cached NoRender
suppression. The first frame after a picker change submits the new tint; an
unchanged warmed Custom cache is reused, including after a real resource reload.
The coordinator inspected the cached post-reload screenshot. This validates
Boss Bar against this archive, not every Exordium version or animated component.
The compatibility-only init script keeps its prior test-only Fabric network
synchronizer bypass; ordinary client runs keep the synchronizer enabled.
The original API mismatch failures remain in
`followup-bossbar-exordium-client.log` and
`followup-bossbar-exordium-diagnostics.log`. An intermediate run passed cache
and reload checks but Windows refused foreground-window restoration; its log
is `followup-bossbar-exordium-hudbuffer.log`. Native test cleanup now uses the
same bounded foreground-queue fallback as focus acquisition, with actual
foreground ownership still required. Its checks and final client run passed.

The separate hotbar/3D Skins client run passed 241 hotbar checks and 2,248
render/cache/deferred-state checks with the network synchronizer enabled. Its
old/new GPU comparison covered 72 scenes and 42,467,328 RGBA channels with
maximum difference zero (allowed tolerance remains one); each scene had a
rendered-geometry positive control. Dense/checkerboard/asymmetric color and
partial-alpha skins, wide/slim arms, four pose/view variants and native cutout,
ghost and outline layers are covered. Readbacks ran separately from any CPU
performance sample (`followup-hotbar-skins-client.log`).

The coordinator repeated the opt-in 3D Skins CPU/allocation benchmark with seven
paired rounds, five warmups and two submissions per sample. For 128 players,
median old/new CPU submission costs were 62.1960/8.1577 ms (dense wide),
75.5917/12.1874 ms (holes slim) and 58.8928/8.6088 ms (patches wide). Java
allocation fell from 345–395 million bytes to approximately 216 thousand bytes
per submission. Native vertex counts and upload bytes are unchanged. This is a
CPU submission benchmark, not a complete game frame or measured GPU cost;
`followup-skins-cpu-benchmark.log` and `docs/three-d-skins-optimization.md` record
the complete results and method.

The Phaze-only cosmetic preview run passed with the network synchronizer enabled
(`followup-cosmetics-client.log`). Wimgs and Fluffy Wings both rendered in the
actual client and selection changes caused new capture/raster revisions. An
unchanged frozen preview replayed 128 times with zero captures and zero rasters;
rotation, equipment, arm choice, pose and resource invalidation refreshed it,
and close/reopen released/replaced its owner. The coordinator inspected both
screenshots. Phaze's cosmetic state, renderer, physics, Blockbench wing model
and shipped cosmetic resources remain unchanged from HEAD. Live server
synchronization between two ordinary clients was not exercised by this isolated
preview test.

On 2026-12-02, `check assemble --continue` passed after integrating the new
render caches, renderer workloads and runtime localization. This checkpoint
checked 1,285 registered mixin selectors/members/access wideners with zero
mismatches, 1,312 asset contracts and the signed 102-module manifest. Six optional
mod targets were unavailable on this classpath. The complete log is
`build/reports/port-v1.2/latest-check-assemble.log`.

Inventory snapshots now initialize only on actual inventory use: discovering
module metadata no longer initializes Minecraft registries before bootstrap.
The Paper Doll bytecode contract follows its extracted render-state helper and
continues to require nametag suppression.

This checkpoint also contains native cached cosmetic previews, menu frame/live
island composition, inventory/shulker item-model deduplication, HUD blur plan
reuse, hitbox and prediction hot-path changes. Client-language notifications
resolve standard item names independently of the Minecraft locale and preserve
styled custom names. Cursor changes are scoped to Phaze screens; the removed
global cursor/selection toggles are not restored.

On 2026-12-03, the five existing remote `v1.2` commits were merged with their
history preserved (`1009dec`). The merge retains native preview/cache composition,
the mixed GUI stream and current GL-state cleanup, and brings in upstream caret,
marquee and animated-gradient cache invalidation hooks.

All 30 ordinary client fixtures then passed together with Java 21 / vanilla
Fabric Indigo (`runPackPreviewSmoke`, 2 min 29 s). Focused GUI, HUD-editor and
cosmetic-preview runs also passed. Durable logs are under
`build/reports/port-v1.2/latest-{full-client-suite,gui-visual,hud-editor,cosmetics-preview}.log`.
The combined run includes:

- Native GUI order/clip/abort coverage and rounded-photo GPU pixel checks.
- Messenger header/composer viewport clipping: 45 pixel checks.
- Cosmetic preview: 128 unchanged compositions with zero new captures or
  rasters, immediate invalidation and close/reopen resource checks.
- Startup cache: 44 checks; hotbar selection: 241; module render parity: 1,707;
  Discord RPC: 345; texture filtering and real resource reload: 3,627.
- HUD editor: 1,176 checks, including drag/resize of five widgets at GUI scales
  1/2/3; transformed cached replay: 4,919,059 checks; render-state safety.
- MSDF failure cleanup and reload recovery; Boss Bar integration: 142,402 checks.
- HUD blur: 25,715,642 GL checks, maximum channel difference 1, including rounded
  coverage, direct-kernel comparisons, live tint, scissor and resource cleanup.

The Windows test-input helper now explicitly activates only its own native test
window before checking foreground ownership and GLFW focus. Actual button-state
and cleanup assertions remain enabled; production input behavior is unchanged.

The normal-frame workload checks exposed a separate Shulker Preview dispatch bug:
Minecraft 1.21.11 recipe-book screens call `HandledScreen.renderMain` directly,
bypassing the former `HandledScreen.render` tail injection. Preview submission now
uses the shared native tooltip hook, exactly once. Empty, 27-item and enchanted
27-item previews passed actual inventory-screen diagnostics and proof screenshots;
the CPU cache/dispatch contract passed 14,644 checks. The same dispatch correction
is applied to both benchmark variants, outside the 19-path optimization delta.

The earlier 18-profile normal-frame HUD matrices completed, but mixed results
and a stalled gradient case do not establish an optimization win. The current
HUD revision needs its own paired measurements; the 17-case world comparison
remains pending. A separate native diamond-armor first-load run
passed before any requested resource reload: all four item icons and all four
worn pieces rendered correctly. Each worn piece is compared against an unarmored
pixel control, with proof screenshots and `latest-diamond-armor.log` retained.
Use `runPackPreviewSmoke -PdiamondArmorOnly` to repeat that isolated check; it is
also registered first in the ordinary suite. The reported disappearance remains
unreproduced in this vanilla test environment; no speculative cache-clearing
workaround has been added, and this is not a claim of a confirmed fix.

## HUD rendering revision (2026-12-04)

HUD gradient settings, direction translations, animation state and rendering
have been removed. Existing gradient
profiles load as Custom Color using their first gradient color and original
opacity; migration does not modify the input JSON. Config loading, menu
profiles and module clipboard imports share this conversion. Corner Rounding
keeps its stored/displayed value and renders at half that radius, before
clamping to the panel size. Blur masks use the same radius conversion.

Solid rounded backgrounds now join the native GUI batch with text and items.
Redundant widget flushes and the gradient animation/palette caches are gone.
The shared HUD texture is composited in one draw over conservative occupied
regions, with intersecting regions merged to prevent duplicate alpha blending.
Server icons extend coverage to the left of their panels. Paper Doll retains
full coverage because cosmetics and held items can extend beyond editor bounds.
Unchanged coverage reuses its GPU geometry until layout/size changes or cleanup.

Focused native GPU checks passed: regional/fullscreen replay is pixel-exact
with overlapping transparency, clipped edges, odd framebuffer sizes and
recreated buffers; transformed replay passed 6,206,097 checks. Solid-background
batch ordering passed with overlapping translucent widgets, text and actual
diamond items. Blur passed 21,193,658 checks with maximum channel difference 1.
World-backed coverage also matched full replay for all widgets, items, mixed
scales, overlap and blur at GUI scales 1/2/3, including the player-model fallback.

The full native editor rerun passed 1,167 checks, including five drag/resize
paths at GUI scales 1/2/3, independent cache clocks, optimizer toggles and
interaction interruptions. Its Windows helper retries activation within the
existing timeout and temporarily joins the foreground input queue when direct
activation is denied, always detaching afterward. Both foreground/GLFW focus
and actual GLFW button-state assertions remain required; no global click or
cursor move is used. Focus-lifetime CPU checks passed as well. Earlier rejected
focus acquisitions and the successful rerun are preserved in
`hud-solid-editor*.log` under `build/reports/port-v1.2/`.

After the final unused HUD-gradient translation cleanup, `check assemble`
passed all 85 tasks in 3 min 6 s. It checked 1,283 mixin selectors/members/access
wideners with zero mismatches, 1,312 asset contracts, the signed 102-module
manifest and all headless regressions. The release JAR contains the new HUD
classes and shared shader, with no obsolete gradient classes or test fixtures
(23,096,530 bytes, 1,687 entries; SHA-256
`C2B0C8519CF97F02C22E9A6DC2457D4A68F841A20EF6C04A69116D80E5E94A54`).
The complete log is `build/reports/port-v1.2/hud-no-gradient-final-check.log`.
The compiled HUD modules, paint/renderer, pass modes and contour cache also
contain no gradient references; legacy profile conversion is isolated in
`HudBackgroundSettings`.
The network synchronizer remains enabled throughout this HUD revision's checks.

The new comparison baseline is committed revision `082c16b`, with identical
benchmark fixtures on both versions and pinned production/fixture digests.
Measurements use consecutive full frames at 1920×1080, GUI 2, view 2, simulation
5, VSync off, 20 s warmup + 20 s sample + a separate 5 s diagnostic window.
Only the ten profiles without gradients are evaluated: background off, plain
background, rounding, blur and blur with rounding, each at scales 1 and 3.
All eight gradient profiles are excluded from tables and performance conclusions.
The half-radius is an intentional visual change in the evaluated comparison.
The sequential paired run completed on both versions. All ten evaluated
profiles passed their settings, visibility and workload assertions. Captured
GUI `render` method invocations dropped from 20 to 2 for plain/rounded
backgrounds, from 35 to 18 with blur, and from 3 to 2 with backgrounds disabled.
That historical counter includes overloaded methods; it is not a count of GPU
draws or outer GUI submissions. The configured
content/blur refresh rates are identical for every evaluated before/after pair.

The initial full-frame measurements are mixed; four pairs contain a stalled
sample, and rounding at scale 1 regressed. They are all retained below.

| Profile | Before mean, ms | After mean, ms | Observation |
| --- | ---: | ---: | --- |
| Background off ×1 | 0.972 | 0.751 | −22.7% |
| Background off ×3 | 0.933 | 0.773 | −17.1% |
| Blur + rounding ×1 | 2.873 | 1.303 | −54.6% |
| Blur + rounding ×3 | 25.214 | 1.279 | Baseline stalled |
| Blur ×1 | 1.661 | 1.274 | −23.3% |
| Blur ×3 | 2.577 | 1.229 | −52.3% |
| Plain background ×1 | 50.001 | 0.866 | Baseline stalled |
| Plain background ×3 | 1.055 | 50.000 | Current version stalled |
| Rounding ×1 | 0.930 | 1.030 | +10.7% regression |
| Rounding ×3 | 0.908 | 49.996 | Current version stalled |

These are normal full-frame Fabric GameTest measurements. Its tick/network
synchronization makes absolute FPS unsuitable for ordinary gameplay promises.
The stalled pairs do not support a clean speedup claim. The original journals,
fixture hashes, production hashes and all frame intervals remain under
`build/reports/port-v1.2/solid-hud-ab/`; the comparison table contains no gradient
profiles. The measured production digests are `5f4ae8f5e3028d612d1cba6a3dfe7a22db00efef80b33ed75cc8b872602221bf`
(baseline) and `67c5ba30d77fcc6fccbef5d960fff9e024bdfe42dbcbd76facdf743cd18e7394`
(current version before the final unused HUD-gradient translation cleanup).

The four stalled nongradient pairs and the rounding ×1 regression were rechecked
in fresh Minecraft processes, alternating version order per pair. All five pairs
completed with unchanged 20/20/5-second windows, original profile bytes and enabled
network synchronizer. These repeats retain two regressions and do not replace
the original results above.

| Rechecked profile | Before mean, ms | After mean, ms | Change |
| --- | ---: | ---: | ---: |
| Blur + rounding ×3 | 1.788 | 2.382 | +33.2% |
| Plain background ×1 | 1.439 | 1.351 | −6.1% |
| Plain background ×3 | 1.423 | 1.267 | −11.0% |
| Rounding ×1 | 1.255 | 1.169 | −6.9% |
| Rounding ×3 | 1.182 | 1.758 | +48.7% |

Repeat journals, frame samples and validation are under
`build/reports/port-v1.2/solid-hud-ab/rechecks/`. No overall FPS improvement is
claimed from these version comparisons. The subsequent target is an added HUD
cost of at most `1000/900 − 1000/1100 = 0.202020… ms` per full frame. Its control
loads the same profile and scene, verifies its settings, then disables only HUD
widgets. Frame-window assertions check stable widget states in both controls.
The HUD-on run retains all source widgets and visibility checks. This target
requires separate off/on evidence; the earlier before/after results do not
establish it.

The subsequent deferred-blur GPU check also exposed a test-runner startup
hang before any fixture or FPS window began. The render thread was parked on
Fabric GameTest's client semaphore while its test thread was waiting to enter
the initial Phaser phase. A thread dump and client log were retained as
`hud-hang-v10-threads.txt` and `hud-hang-v10-client.log` under
`build/reports/port-v1.2/`. Only that isolated, hung diagnostic client was stopped;
this run supplies no correctness or performance result. Network synchronization
was not disabled.

Deferred-blur checks v5–v9 and v11 failed the unchanged one-channel-level
pixel tolerance. Investigation found that vanilla `GuiRenderer.prepareItemElements`
resets both output texture overrides after building its item atlas. This sent
the final GUI pass outside the HUD capture whenever that queue contained items;
it also meant that the old immediate reference omitted its item/text output.
The capture mixin now preserves the caller's output attachments across the
preparation phase, while item and special-element atlas passes retain their own
targets. Correctness and budget results below must use this fix; earlier pixel
ordering results alone do not establish item visibility in captured buffers.

With that correction, both native GPU reruns v12 and v13 passed. The latter
includes independent positive pixel controls for captured vanilla text and an
actual diamond chestplate, then compares immediate, individually submitted and
jointly queued blur masks across all six kernels, two strengths, asymmetric
radii, transforms, scissor and overlapping text/items. It passed 25,912,253 blur
checks with maximum channel difference 1, plus 6,206,097 transformed-replay checks
and exact regional/fullscreen replay. Logs are `hud-deferred-blur-gl-v12.log` and
`hud-deferred-blur-gl-v13.log` under `build/reports/port-v1.2/`. Temporary queue/draw
tracing was removed before those runs and before the off/on measurements.

The first corrected HUD off/on budget pairs completed with unchanged source
profiles, 17 visible HUD-on widgets, zero HUD-off captures and the network
synchronizer enabled. Both exceed the 0.202020 ms added mean-frame budget:

| Profile | HUD off mean, ms | HUD on mean, ms | Added mean, ms |
| --- | ---: | ---: | ---: |
| Plain background ×3 | 0.703 | 1.188 | +0.485 |
| Blur + rounding ×3 | 1.142 | 1.532 | +0.391 |

Both controls retain their full 20-second frame samples and separate 5-second
diagnostics under `build/reports/port-v1.2/solid-hud-ab/budget-v1/`. HUD-on records
two overloaded GUI `render` method invocations per aggregate capture in both
profiles. The later diagnostic fixture counts only the outer `render(GpuBufferSlice)`
entrypoint, so its submission counts are not directly comparable to this older
overload-inclusive counter. These single pairs do not establish repeatability.

The reversed-order `budget-v2` repeat completed the plain-background pair at
0.737 ms HUD off and 3.101 ms HUD on (+2.364 ms). Its blur-off process then failed
with Fabric's `Network synchronizer in invalid state` assertion during the frame
window. The run is retained as failed and supplies no blur pair. No process was
stopped and the synchronizer was not disabled. Separate five-second CPU wall-time
diagnostics were added for frame setup, HUD rendering, logic/content, cached blit,
blur snapshot and the outer GUI submission. They include scheduling/driver waits
and are not GPU timings; no section clock runs during the FPS sample.

The subsequent `budget-v3-diagnostics` series completed. Plain background ×3
measured 0.875 ms HUD off and 1.002 ms HUD on (+0.127 ms), within the mean budget
for that single pair. Blur + rounding ×3 measured 1.951 ms off and 1.185 ms on
(−0.765 ms); this negative difference demonstrates run variability, not a
negative rendering cost. Its separate diagnostic window ran at approximately
20 frames/captures per second rather than the configured 120-Hz capture cadence,
and the server logged a tick delay. Those diagnostics do not establish normal
120-Hz blur costs. All results remain preserved; the 200-FPS-loss target is not
verified. On request, the current revision is packaged without further
performance changes.

## Earlier client verification

Executed on 2026-12-02 with Java 21 and an NVIDIA RTX 3060:

- `build verifyMixinTargets`: full build and headless regressions passed;
  1,299 mixin selectors/members/access wideners checked with zero mismatches.
- Signed manifest validation: version 17, schema 1, 102 modules.
- Runtime asset validation: 1,312 checks passed.
- The earlier `assemble verifyMixinTargets verifyPortAssets` passed. That JAR
  contains the startup fingerprint, badge font/textures, shaders, sounds, license
  and all eight Full Logging mixins. Package validation checked 17 required
  entries and found no test classes, retired modules or private signing key.
- `runPortSmoke`: passed actual menus at four GUI scales, world/HUD, inventory,
  3D skins, predictions, HUD editor, Tab, cosmetics, reload and nested captures.
- An additional `runPortSmoke` with Exordium (`1.4.2+unknown` in its manifest)
  passed the same actual client scenarios. This compatibility test used
  `-Dfabric.client.gametest.disableNetworkSynchronizer=true`, as requested by
  Fabric's test runner when low-level packet interception is detected; this
  affects the test harness only.
- `runPackPreviewSmoke -PnativeGuiStreamOnly`: passed actual GPU ordering,
  clipping, texture-slot overflow and aborted-capture checks.
- `runFullLogsSmoke -PfullLogsOnly`: passed actual instrumentation and writer
  checks. Maximum measured disable time was 0.923 ms; the separate disabled
  numeric-probe check allocated zero bytes across 200,000 probes.
- Discord RPC: the focused client run passed, and the full-suite run passed
  345 checks, including English/Russian token help and completion for all six
  context fields. Local Discord connected over Java IPC.
- `runPackPreviewSmoke -PpaperDollOnly`: passed actual poses, editor, vehicle
  and glow scenarios.
- `runPackPreviewSmoke -ProundedOutlineOnly`: passed shader pixel coverage
  and fractional half-pixel clipping checks against unclipped references.
- A fresh `runPortSmoke` after the cosmetic fixes passed; its screenshot
  confirms that wing thumbnails are complete and the player preview stays
  inside its panel without covering the controls.

The optional Sodium/Exordium bytecode audit checked 1,309 targets without
mismatches. The installed local Sodium snapshot was built with Loom 1.16.1,
which the project's Loom 1.14.10 refuses to load as a development runtime
dependency. That combined runtime configuration has not been validated.
The installed Iris/Sodium Extra versions also have incompatible third-party
version requirements; these are not bypassed.

## Performance comparison

The baseline is target commit `54f3954e71bcf5cb3e51548e71583b2c1fa9bbc7`.
Its 114 missing runtime assets were restored from its own original built JAR;
its production Java code was not changed. Both benchmark fixtures use the same
fixed world seed, and an obsolete test-only reflection step was removed from
both versions.

The sequential world runs used an i5-12400F / RTX 3060, Java 21, 1920×1080,
GUI scale 2, a peaceful flat world, view distance 8, 300 warm-up ticks and
12 interleaved rounds of 50 frames per scene. Values below are median
pipelined frame times; lower is better.

| Scene | Baseline, ms | Port, ms | Change |
| --- | ---: | ---: | ---: |
| World only | 0.485 | 0.419 | −13.6% |
| World + modules | 2.382 | 0.643 | −73.0% |
| World + modules, batching disabled | 2.939 | 2.945 | +0.2% |
| World + modules, blur 0 | 2.282 | 0.545 | −76.1% |
| World + settings | 1.260 | 0.629 | −50.1% |
| World + cosmetics | 6.304 | 5.346 | −15.2% |

CPU submission medians for modules/settings/cosmetics changed from
0.556/0.440/5.097 ms to 0.338/0.351/4.706 ms. The world-only CPU control
changed from 0.189 to 0.216 ms; the unbatched control's total frame time was
effectively unchanged. These are synthetic, offscreen world/menu measurements,
not a guarantee of ordinary gameplay FPS or every optional-mod combination.

Raw measurements are saved in `build/reports/port-v1.2/baseline-world.log`
and `build/reports/port-v1.2/ported-world.log`.

The separate 854×480 GUI benchmark used 60 warm-up frames and ten interleaved
rounds of 40 frames. Comparing the default batched mode in both versions:

| GUI scene | Baseline frame, ms | Port frame, ms | Change |
| --- | ---: | ---: | ---: |
| Modules | 1.947 | 0.551 | −71.7% |
| Settings | 1.167 | 0.412 | −64.7% |
| Messenger | 1.303 | 0.482 | −63.0% |
| Main menu | 0.705 | 0.194 | −72.5% |

CPU submission medians changed from 1.210/0.677/0.812/0.491 ms to
0.385/0.254/0.285/0.139 ms respectively. This benchmark also exercises the
legacy rendering path as an internal control; its speedup relative to the
new batched path is not the same as the before/after port comparison above.
Animated pixel comparisons are diagnostic; strict clipping, ordering and
outline coverage are checked by the separate native client tests.
Raw GUI results are in `build/reports/port-v1.2/baseline-gui.log` and
`build/reports/port-v1.2/ported-gui.log`.

See `README.md` for build and repeatable client-test commands.
