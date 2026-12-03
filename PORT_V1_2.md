# Phaze 1.2 port to Minecraft 1.21.11

Upstream reference: `Phaze-Client-1.21.4`, branch `v1.2`, commit
`474506db20ed5fd8248c3554636f45a07e200440` (2026-11-30).
The comparison covered all 87 commits after upstream `v1.1`. Implementation
was split among ten workers, followed by integration and actual client tests.

The target remains Minecraft 1.21.11 / Fabric Loader 0.18.1 / Java 21.
Rendering, input events, entity previews and mixin descriptors use the
1.21.11 APIs rather than importing incompatible 1.21.4 implementations.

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
- Updated the signed module manifest to version 17 with 102 modules,
  packaged the MIT license and added a deterministic startup fingerprint.

Existing config persistence, server restrictions/retries and native 1.21.11
HUD/cosmetic compositing are preserved. Reverted upstream badge experiments
and the reverted square Configs cards are not reintroduced.

## Latest integration checkpoint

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

Paired 18-profile HUD / 17-case world normal-frame benchmarks remain pending.
No new FPS result is claimed. A separate native diamond-armor first-load run
passed before any requested resource reload: all four item icons and all four
worn pieces rendered correctly. Each worn piece is compared against an unarmored
pixel control, with proof screenshots and `latest-diamond-armor.log` retained.
Use `runPackPreviewSmoke -PdiamondArmorOnly` to repeat that isolated check; it is
also registered first in the ordinary suite. The reported disappearance remains
unreproduced in this vanilla test environment; no speculative cache-clearing
workaround has been added, and this is not a claim of a confirmed fix.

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
