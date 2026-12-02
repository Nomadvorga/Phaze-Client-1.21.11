# Normal-frame world rendering benchmark

`runWorldRenderBench` runs one dedicated test entrypoint and its test-only probes.
It creates a disposable integrated-server world and isolates its game directory,
`APPDATA` and `user.home`. It requires an explicit build identifier and report
directory. Do not launch it concurrently with another client or GPU benchmark.

```powershell
$revision = git rev-parse HEAD
.\gradlew.bat runWorldRenderBench -PworldRenderBenchOnly `
  "-PworldBenchBuildSha=$revision" -PworldBenchLabel=after `
  "-PworldBenchReportDir=D:/benchmarks/phaze/world" --no-daemon
```

Use the committed revision only when it describes the tested production tree;
record a separate source digest for an overlay or dirty tree. The report also
hashes loaded target classes, benchmark settings and the shared scene profile.

There are 17 primary cases:

- Predictions, HitRange and native debug hitboxes with 1, 10 and 50 real entities.
- PaperDoll with diamond gear.
- Inventory HUD empty and full, and vanilla InventoryScreen empty and full.
- Shulker preview empty, full and full with real enchantments.

The full inventory workload has 27 occupied visible slots and nine item-model
groups. The full shulker workload has 27 distinct types. HitRange uses Thick mode
with 60 segments; results cannot establish a gain in the separately optimized
Line/Filled CPU paths. Hitbox counts exclude vanilla eye/look extras.

The scene uses seed `47450620261202`, 1920×1080, GUI scale 2, view distance 2,
simulation distance 5, VSync off and the vanilla unlimited FPS setting. Time,
weather, camera and fixture positions are fixed. The metadata records exact
settings, equipment and contents. Sodium and Iris must be absent.

Each case has 20 seconds of warmup, 20 seconds of sampled normal client-frame
intervals, then five separate seconds of workload diagnostics. Diagnostic IDs,
submitted geometry, item-model counts and screenshots must pass before a case
is accepted. The timed phase has no screenshots, readbacks, workload probes or
manual `glFinish`. Samples retain outliers; FPS is 1000 divided by the arithmetic
mean interval in milliseconds. Median uses the midpoint for an even sample
count; p95/p99 use nearest rank.

Fabric GameTest synchronizes server/client work once per tick. Its waits are
included in the raw intervals. Compare paired runs under the same harness;
absolute FPS is not a prediction of a normal PrismLauncher session.

Optional smoke parameters are `-PworldBenchCases=<comma-separated-case-ids>`,
`-PworldBenchWarmupSeconds=2`, `-PworldBenchSampleSeconds=2` and
`-PworldBenchDiagnosticsSeconds=2`. Short or subset runs validate the harness
only and must not be presented as the full matrix. Case identifiers are defined
by `WorldRenderBenchmarkScenes.cases()`; unknown identifiers fail closed.

Reports are written progressively under a unique run directory: `metadata.json`,
`progress.json`, `summary.csv`, per-case JSON, raw nanosecond CSV and screenshots.
Interrupted and failed cases remain identifiable. Compare only passed cases with
matching profile and case-setting hashes, and preserve both raw result sets.
