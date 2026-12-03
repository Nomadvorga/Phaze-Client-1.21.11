# Full-frame HUD effects benchmark fixture

This test-only fixture measures the 18 preserved primary profiles. Its dedicated run, resource selector and benchmark-only mixins are registered in `build.gradle` and the test resources. Do not launch the existing GUI benchmarks as a substitute: those contain manual rendering and `glFinish` timing.

## Files

- `java/vorga/phazeclient/implement/features/modules/hud/HudEffectsBenchmarkClientTest.java`: sole-entrypoint Fabric client gametest, isolated profile loading, reproducible world/player setup, full-frame windows, assertions, reporting.
- `java/vorga/phazeclient/testsupport/HudEffectsBenchmarkData.java`: pinned primary filename/hash allowlist, CPU sampler/statistics, atomic forced JSON/CSV publication.
- `java/vorga/phazeclient/testsupport/HudEffectsBenchmarkProbe.java`: render-thread probe and separate diagnostic counters.
- `java/vorga/phazeclient/mixins/test/HudEffectsBenchmarkMixins.java`: benchmark-only frame/capture/layout instrumentation.
- `java/vorga/phazeclient/testsupport/HudEffectsBenchmarkChecks.java`: CPU-only executable contract checks. Not a client gametest entrypoint.

## Dedicated registration contract

The test manifest registers this entrypoint before its final ordinary fixture, so excluding benchmarks leaves valid default-suite JSON:

```json
"vorga.phazeclient.implement.features.modules.hud.HudEffectsBenchmarkClientTest"
```

Keep the normal resource filter that excludes every `BenchmarkClientTest`. Add a dedicated `hudEffectsBenchOnly` branch **before** the existing selector chain, using `else if` for the current branches. Otherwise the current default filter would remove the selected fixture a second time.

```groovy
def hudEffectsBenchOnly = project.hasProperty('hudEffectsBenchOnly')
inputs.property 'hudEffectsBenchOnly', hudEffectsBenchOnly
if (hudEffectsBenchOnly) {
    filesMatching('fabric.mod.json') {
        filter { String line ->
            if (line.trim().startsWith('"mixins"')) {
                return '  "mixins": ["phaze-hud-effects-benchmark.mixins.json"]'
            }
            if (line.contains('"vorga.')) {
                return line.contains('HudEffectsBenchmarkClientTest')
                        ? line.replaceFirst(/,\s*$/, '') : null
            }
            return line
        }
    }
} else if (/* existing selector condition, unchanged */) {
    // existing dedicated fixture selection
} else {
    // existing default exclusion of BenchmarkClientTest
}
```

Create `src/test/resources/phaze-hud-effects-benchmark.mixins.json` with exactly:

```json
{
  "required": true,
  "package": "vorga.phazeclient.mixins.test",
  "compatibilityLevel": "JAVA_21",
  "client": [
    "HudEffectsBenchmarkMixins$Frame",
    "HudEffectsBenchmarkMixins$Batch",
    "HudEffectsBenchmarkMixins$Child",
    "HudEffectsBenchmarkMixins$WorldSnapshot",
    "HudEffectsBenchmarkMixins$Layout"
  ],
  "injectors": { "defaultRequire": 1 }
}
```

Only the dedicated generated **test** manifest should select that mixin config. Keep it out of `src/main/resources`, production manifests, the production JAR, and the normal test suite. `render(Z)V` is the private full-frame MinecraftClient method, not GameRenderer.render. The other four hooks use existing Phaze methods with `remap = false`; the frame hook uses normal Loom mappings. The hooks were checked against both the preserved before-main sources and the current named 1.21.11 API. Actual Mixin transformation still needs the coordinator's smoke run.

Add a dedicated Loom run named `hudEffectsBench`, using `client()`, `source sourceSets.test`, and `runDir 'build/hud-effects-bench-client-test'`. VM arguments:

```text
-Dfabric.client.gametest
-Dfabric.client.gametest.modid=phaze_preview_tests
-Dphaze.rules.api=http://127.0.0.1:1
-Dphaze.hudEffectsBench.enabled=true
```

The generated task should be `runHudEffectsBench`. Set its `APPDATA`, `user.home`, and `phaze.hudEffectsBench.sandbox` to the **same absolute run directory**. The basename must start with `hud-effects-bench`. External coherent baseline builds may use their own equivalent directory; no hardcoded project root is required by the fixture.

Forward these Gradle project properties explicitly to the child Java process (a `-D` on Gradle alone does not guarantee propagation):

| Gradle property | Java system property suffix after `phaze.hudEffectsBench.` |
| --- | --- |
| `hudEffectsProfilesDir` | `profilesDir` |
| `hudEffectsManifest` | `manifest` |
| `hudEffectsOutputDir` | `outputDir` |
| `hudEffectsVariant` | `variant` |
| `hudEffectsPair` | `pair` |
| `hudEffectsProfiles` | `profiles` |
| `hudEffectsOrderSeed` | `orderSeed` |
| `hudEffectsWarmupSeconds` | `warmupSeconds` |
| `hudEffectsSampleSeconds` | `sampleSeconds` |
| `hudEffectsDiagnosticSeconds` | `diagnosticSeconds` |
| `hudEffectsMaxFrames` | `maxFrames` |

Run-task configuration fails **before Java starts** unless `-PhudEffectsBenchOnly` is present and the processed `build/resources/test/fabric.mod.json` has exactly the one benchmark entrypoint above and exactly the one benchmark mixin config. The fixture repeats the entrypoint/opt-in assertions. The selector is a `processTestResources` input, preventing reuse of another selection's resources. Both preserved input paths and a separate output directory must be supplied explicitly.

## Coordinator commands, after registration

From `D:\projects\Phaze Client 1.21.11`, coordinator only:

```powershell
& .\gradlew.bat compileTestJava processTestResources -PhudEffectsBenchOnly --console=plain
```

CPU data/report checks are opt-in because the preserved private profiles are not distributed with the repository:

```powershell
& .\gradlew.bat verifyHudEffectsBenchmarkData `
  '-PhudEffectsProfilesDir=C:\Users\PC\AppData\Local\Temp\opencode\phaze-hud-effects-ab-20261202\profiles' `
  '-PhudEffectsManifest=C:\Users\PC\AppData\Local\Temp\opencode\phaze-hud-effects-ab-20261202\profiles-manifest.json' `
  --console=plain
```

Short one-profile smoke (three strictly positive duration overrides; not publishable as a default-duration measurement):

```powershell
& .\gradlew.bat runHudEffectsBench -PhudEffectsBenchOnly `
  '-PhudEffectsProfilesDir=C:\Users\PC\AppData\Local\Temp\opencode\phaze-hud-effects-ab-20261202\profiles' `
  '-PhudEffectsManifest=C:\Users\PC\AppData\Local\Temp\opencode\phaze-hud-effects-ab-20261202\profiles-manifest.json' `
  '-PhudEffectsOutputDir=C:\Users\PC\AppData\Local\Temp\opencode\phaze-hud-effects-results' `
  -PhudEffectsVariant=after -PhudEffectsPair=smoke-1 `
  '-PhudEffectsProfiles=blur_gradient_rounding_x3.Phaze' `
  -PhudEffectsWarmupSeconds=2 -PhudEffectsSampleSeconds=2 -PhudEffectsDiagnosticSeconds=2 `
  --console=plain
```

For the full 18-profile matrix, omit `hudEffectsProfiles` and all three duration overrides. Defaults are **20 s warmup + 20 s sampling + 5 s separate diagnostics per profile** (at least 13.5 minutes total plus world/setup/report overhead). For a baseline use `-PhudEffectsVariant=before` in the coordinator's coherent external baseline with the exact same fixture, mods, Java/heap, scene, and profiles. Do not compare the whole old project against the whole current project.

`profiles` is an optional comma-separated sequence of exact primary filenames, with no duplicates or whitespace normalization. It permits coordinator-controlled single-case/interleaved A/B runs. `orderSeed` optionally shuffles the selected list reproducibly with Java Random; record the same sequence/seed and pair tags on both sides. No stress profiles, directory auto-import, `.bak`, or `vorga` selection is possible. Regardless of selection the entire 18-file primary manifest is checked against the pinned hashes.

## Measurement, scene, and output contract

- A test-only TAIL hook timestamps successive ordinary `MinecraftClient.render(boolean)` completions. Intervals include scheduled/tick work, world/HUD rendering, buffer swap, and ordinary loop overhead. No manual render loop, GPU query, `glFinish`, forced swap interval, screenshot, or per-frame log is used. This is application frame throughput, not display scanout or a GPU fence latency measurement.
- All intervals are retained in a preallocated primitive `long[]`. `maxFrames` defaults to 1,000,000 (8 MB of interval storage); exhaustion invalidates the case instead of dropping or overwriting samples. Warmup ends at a real frame boundary, the first sample endpoint only primes the sampler, and the final complete interval is retained even if it crosses the requested deadline.
- FPS is `1000 / arithmetic mean frame milliseconds`. Median/p95/p99 use linear interpolation at `(n-1)*p`. JSON and CSV report requested/actual durations, sample count, exact source filename/hash, effect, and **HUD** scale; GUI scale stays 2.
- Scene v1: Fabric consistent flat world, seed `47450620261202`, no structures/mob spawning, peaceful creative player at `(0.5,81,0.5)`, yaw/pitch 0, fixed stone/brick platform and striped wall, time 6000, clear weather. The world/server/game ticks continue. Equipment, all inventory slots, two infinite particle-free potion effects, health/food/XP are populated. HUD layouts/positions are never rearranged. No editor/chat screen is used.
- Client settings: 1920x1080 framebuffer, GUI scale 2, view distance 2, simulation distance 5, VSync off, vanilla Unlimited sentinel 260 (Minecraft skips its limiter at this value), AFK limiting disabled through the normal MINIMIZED option, first person, FOV 70, Fancy preset, clouds off, view bob off. Sodium and Iris cause a fail-fast. Runtime GL identity, mod versions, resource-pack IDs, Java/heap/processor count are recorded for checking paired runs.
- Profiles load via the actual ConfigManager from checksum-verified `CREATE_NEW` scratch copies under the isolated run directory. Preserved input files are read-only to this fixture. Original Prism/APPDATA locations are never imported into or written. The explicit sandbox, runDirectory, APPDATA, and user.home must resolve to the same dedicated location. Outputs must be separate from preserved inputs.
- Non-widget modules, FakeFPS, and PaperDoll/PlayerModel are disabled. Every source-enabled current widget stays enabled, with exact source HUD scale and all saved widget settings verified against ConfigManager's live serialization. HUDOptimizer must stay enabled with Refresh Rate 10 and Blur Background FPS 120. The existing renderer promotes compositions with live blur or animated gradients to a 120 Hz batch target; static compositions retain 10 Hz. The probe checks both saved settings and the independently expected live batch target every frame, recording `expectedBatchRefreshHz`. Full source setting assertions run outside sampling; scene and scale assertions run at gametest tick boundaries.
- There are 17 source-enabled widgets plus HUDOptimizer in every primary profile. `blur_gradient_x3.Phaze` also has `tnt_countdown` enabled in the source; this is a non-HUD override and is explicitly reported as disabled. If the finalized registry removes an enabled source widget, its ID appears under `sourceWidgetsAbsentFromCurrentRegistry` rather than being silently counted as rendered. New current widgets absent/disabled in the source remain disabled.
- Each run creates `<outputDir>/<variant>-<UUID>/`. `case-NN.json` journals, cumulative `results.json`, and `results.csv` are written at case start, immediately after FPS sampling, and after diagnostics. Files are forced to disk before atomic replacement (with a fallback if atomic moves are unsupported). An interrupted sampled case has status `sampled_diagnostics_pending` and `validForComparison=false`; only completed visibility-verified cases get true.
- Diagnostic counters are enabled only in the separate diagnostic window: batch captures, aggregate child captures, world-to-HUD blur snapshots, and layout callbacks/bounds for every observed widget. They are capture/layout observations, not GPU timings or screenshot/pixel proof. Missing/offscreen current widgets invalidate the case; partial clipping is recorded, not repaired. Diagnostics cannot contribute samples to FPS.
- Fabric's client gametest tick/server synchronization remains active and is explicitly recorded. This avoids unsafe changes to framework internals, but adds a common harness cost around tick boundaries. Compare only identical harness/runtime conditions; do not equate absolute FPS to the user's Prism screenshots. Actual window/GPU smoke, widget visual inspection, and paired A/B execution remain coordinator work. The fixture never claims that 120 Hz was observed merely because 120 was configured; inspect the separate diagnostic counters for the final implementation.

## CPU-only verification performed by worker9

Isolated Java 21 compilation of all five Java files passed without Gradle. `HudEffectsBenchmarkChecks` passed **1967 checks**, including all 18 source SHA-256s, every enabled source widget's effect/scale matrix, exact selections/rejections, positive durations, frame boundaries/outliers/overflow/statistics, pending diagnostics journals, and CSV persistence. No client, GPU, or Gradle was launched. The tests used the existing named/remapped dependency jars and compiled project APIs, not a full rebuild of concurrent production edits.

Compiler args and logs: `C:\Users\PC\AppData\Local\Temp\opencode\phaze-worker9-hud-effects-checks\compile.args`, `compile.log`, `checks.log`. CPU checks need only the isolated classes directory plus Gson on the runtime classpath; the Java main class is `vorga.phazeclient.testsupport.HudEffectsBenchmarkChecks`, with arguments `profiles-directory manifest-json disposable-cpu-output-directory`.
