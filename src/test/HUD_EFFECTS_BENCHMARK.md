# Full-frame HUD effects benchmark

[Engine matrix](#engine-matrix) · [One panel at a time](#one-panel-at-a-time) · [Paired comparison](#paired-comparison) · [Reading a report](#reading-a-report) · [Preserved profiles](#preserved-profiles) · [Porting checks](#porting-checks)

## Engine matrix

Run the Fabric client from the repository root with JDK 21, an available OpenGL display and a window that can hold 1920 × 1080. Keep the test window unminimized. Choose an output folder outside `build` so that `clean` preserves the reports. No external profiles are required for this mode.

```powershell
$out = Join-Path $env:TEMP 'phaze-hud-measurements'
.\gradlew.bat runHudEffectsBench -PhudEffectsBenchOnly '-PhudEngineScenes=matrix,editor-matrix,colors,small' "-PhudEffectsOutputDir=$out" -PhudEffectsVariant=after -PhudEffectsPair=ab-1
```

For a shorter run append `-PhudEffectsWarmupSeconds=4 -PhudEffectsSampleSeconds=8 -PhudEffectsDiagnosticSeconds=3`. The standard windows are 20, 20 and 5 seconds per case. A shorter run is marked `smokeDurations`. Repeat with the same durations, scene order, Java, heap, mods, driver, resource packs and foreground conditions on both versions. Keep unusual samples and repeat them with a control on either side. Compare the controls before attributing an FPS difference to the engine.

[HudEngineScenes](java/vorga/phazeclient/implement/features/modules/hud/HudEngineScenes.java) expands the comma-separated list in order. Repeated controls are intentional. `matrix` expands to `off`, five effects at each of `_x05`, `_x1`, `_x3`, then `off`. `editor-matrix` does the same with the `chat-` prefix and an empty ChatScreen. Both matrices plus `colors,small` produce 36 cases. A single subset such as `off,both_x1,off,chat-off,chat-both_x1,chat-off` works too.

| Selector | Visible content or requested effect |
| --- | --- |
| `off`, `chat-off` | Disable every rectangular widget and every module whose primary or secondary category is HUD. The ordinary game GUI remains active. |
| `text_x05` | All HUD modules with their actual content, including items, icons and the player model. No configurable panel background or border. |
| `background_x1` | Content with fill and a one-unit border. |
| `blur_x1` | Background and border with blur slider 12 and square corners. |
| `rounded_x3` | Background and border with corner radius 5 and no blur. |
| `both_x1` | Background and border with blur 12 and rounding 5. |
| `full`, `large`, `chat` | Shortcuts for `both_x1`, `both_x3` and `chat-both_x1`. |
| `colors`, `small` | Start from `both_x1`. The first changes the FPS label color on each GameTest poll. The second uses blur slider 2. |
| `medium`, `max`, `chat-max` | All panels at 1× with fill, border and rounding 5. Use slider 16 in the world, slider 32 in the world or slider 32 in chat, respectively. |
| `full-live`, `medium-live`, `max-live`, `chat-max-live` | Identical profiles to the selectors without the suffix. A test-only mixin forces a fresh filter on each capture in both timing windows. |
| `fps_only`, `map_only`, `speed_only`, `doll_only` | Enable one panel in the world at 1× with automatic scheduling. The counter wakes on changes to the game FPS. Map, movement and model target 120 Hz. |
| `slow_blur` | Use the FPS panel with background blur 12 and no border. The world input and batch target 120 Hz. |
| `open-off`, `open` | Alternate the world and an empty chat every 250 ms with widgets off or with all panels, blur 12 and rounding 5 at 1×. |
| `turn`, `turn-max` | Use slider 12 or 32, respectively. Sweep the camera ±30° at up to 360°/s with the same all-panel effects, leaving the player in place. |

[HudFrameExercise](java/vorga/phazeclient/testsupport/HudFrameExercise.java) runs only in the isolated client. Try `-PhudEngineScenes=open-off,open,turn,open,open-off` with `-PhudEffectsDiagnosticSeconds=15`. The opening and closing timers include the call to `setScreen` at render TAIL and the whole next frame through its TAIL. The diagnostic window records counts, median, nearest-rank p95 and maximum in milliseconds. Read `openScreenMs` and `closeScreenMs` for the call itself. `openHudMs` and `closeHudMs` cover the client thread inside `CustomHudRenderer.renderFrame`, including driver waits. The enclosing frame timers include both. Do not add independent medians. For `open`, each first frame must present a new batch with new world input and at least one actual Kawase run. Check `staleTransitions` and `exerciseVerified`. This measures transitions after warm-up. It excludes keyboard delivery, display scanout and cold startup. No OS input is generated.

In `turn` and `turn-max`, the driver sets current and previous yaw together for the following frame. Diagnostics compare the player's yaw with the yaw at the most recent presentation that included new input and a Kawase run. This frame-level check cannot attest to each individual panel. The mean is per observed game frame starting at the first fresh sample. The gap measures orientation, not a pixel difference or perceived quality. Check `motionSamples`, `changedBlurAngles`, `meanBlurYawGapDegrees` and `maxBlurYawGapDegrees`. Only these scripted scenes change the reference camera or screen while a window runs. They restore the starting view between windows.

For an in-process comparison, use `-PhudEngineScenes=max-live,max,max,max-live,medium-live,medium,medium,medium-live,chat-max-live,chat-max,chat-max,chat-max-live`. Alternate the order and check the controls and stalls before interpreting FPS. Inspect `forceLiveFilter` in each case. Count `kawaseRuns` across the entire diagnostic window, including grouped passes and individual misses. `kawaseFramesPerSecond` counts game frames containing at least one such run, regardless of the number of regions or draw calls. A fresh source can still reuse completed regions. A steady 120 Hz composition should approach 100 Hz of filtered frames at sliders 12 and 16, and 60 Hz at 32. Slider 2 samples the source directly and produces zero Kawase runs. Movement, long frames, incomplete coverage and screen changes can increase the fraction of fresh results.

The singleton scenes test scheduling independently of the full workload. For `fps_only`, read `fpsLabelCheckedFrames`, `fpsSourceChanges` and `fpsLabelOnlyOnChange`. A changed source must be visible in the same rendering pass, with a blit on every diagnostic frame and at most one initial composition outside the count of changes. These values compare the label cache with Minecraft before its end-of-frame counter update. They do not compare pixels with another client. Read `batchCapturesPerSecond` and `hudBlurWorldSnapshotsPerSecond` separately from FPS. Timing targets are upper bounds on periodic work under ideal frame pacing. Low or uneven game FPS can prevent reaching them.

The five effect selectors accept all three scales and the optional `chat-` prefix. The fixture resets transforms, sets and reads back HUD scale and effects, enables all rectangular panels and modules in either HUD category, keeps Paper Doll visible and enables the title preview. The engine schedules dynamic scenes at 120 Hz. Controls require active frame hooks and zero panel renders, captures, replays or blur inputs. A failed scale check means the client clamped a requested value. Port the common lower limit before comparing a 0.5× scene to a build with a different limit.

The scene uses a consistent world with seed `47450620261202`, a peaceful creative player at (0.5, 81, 0.5), a platform and a striped wall, clear weather, armor, populated inventory and two status effects. World and client ticks continue. The framebuffer is 1920 × 1080 with GUI scale 2, view distance 2, simulation distance 5, first person, FOV 70, Fancy, clouds and bobbing off, VSync off and the vanilla unlimited setting. The fixture rejects Sodium and Iris. The sandbox, run directory, APPDATA and user.home resolve to the dedicated test directory. Do not substitute a normal launcher profile.

## One panel at a time

Use the development client directly. The scan reads the registered rectangular panels in order, skips world-space Nametag and inserts an empty chat control before each group of up to eight panels and after the last group. The empty chat editor shows previews even for panels that need an event in the world. Each panel runs at 1× with its configurable background and border disabled. Each diagnostic must observe the single requested panel. A preview can be cheaper or more expensive than live data.

```powershell
$out = Join-Path $env:TEMP 'phaze-hud-measurements'
.\gradlew.bat runHudEffectsBench -PhudEffectsBenchOnly -PhudEngineScenes=widgets "-PhudEffectsOutputDir=$out"
.\gradlew.bat runHudEffectsBench -PhudEffectsBenchOnly '-PhudEngineScenes=chat-off,widget-paper_doll,widget-inventory_hud,chat-off' "-PhudEffectsOutputDir=$out"
```

If any selector is `widgets` or `widget-<module identifier>`, all cases in that invocation default to 2 seconds of warm-up, 7 seconds of frame sampling and 1 second of diagnostics. Scene setup, report writes, control settling and startup take additional time. Explicit duration options still take precedence. Other invocations retain 20/20/5. For each run, compare frame time and p99 with the surrounding controls and verify the achieved refresh rate. Avoid adding isolated panel timings together because the full scene shares captures, blur and draws.

If Fabric stops the benchmark with a network synchronizer assertion, use `-PhudEffectsDisableNetworkSync` for both sides of a comparison. This disables the Fabric test packet barrier for this task only. Client and server tick synchronization remains enabled. Verify `networkSynchronizerDisabled` in each report. A server stall can still distort FPS even in an empty control.

## Paired comparison

Use `compare` for three world samples and one sample with the chat editor open. Each active sample has a control immediately before and after it. The HUD is at 1× with fill, border, blur 12 and rounding 5. In the editor the controls keep chat open. The normal Minecraft GUI is visible throughout. The always-active theme stays enabled. Each sampled frame checks every HUD module. The per-case `hudWidgetsOffControl` flag identifies controls inside mixed runs.

```powershell
$out = Join-Path $env:TEMP 'phaze-hud-measurements'
.\gradlew.bat runHudEffectsBench -PhudEffectsBenchOnly -PhudEngineScenes=compare "-PhudEffectsOutputDir=$out" -PhudEffectsVariant=candidate -PhudEffectsPair=hud33 -PhudEffectsWarmupSeconds=3 -PhudEffectsSampleSeconds=7 -PhudEffectsDiagnosticSeconds=2
node scripts/compare-hud.mjs baseline1/results.json baseline2/results.json -- candidate1/results.json candidate2/results.json
```

Pass the actual report paths in each group. On a compatible older bench use `off,both_x1,off,both_x1,off,both_x1,off,chat-off,chat-both_x1,chat-off` in the same order. Match settings, including 120 Hz for both content and blur on versions with manual controls. Use the same pair label on both builds. The script checks the environment, schema and pair label, scene sequence, visible panel set, 40 unique panel IDs when enabled, auxiliary modules, empty controls and run IDs. It cross-checks the reported FPS and refresh rates against the counters and actual window lengths. Only the baseline may additionally enable the retired scheduler module during active samples. It retains every supplied window. Inspect `before` and `after` for load shifts. If a control collapses, keep its report and repeat the run. State any exclusions alongside the summary.

Each pair uses the average of the adjacent control FPS values. Frame cost uses the average of their mean frame times. Losses and percentages are computed per pair, then summarized independently by median. `gainFps` subtracts the two medians with panels enabled. `savedMs` compares incremental frame times, reducing the influence of different control speeds. A blank HUD does not disable the vanilla GUI or the rest of the client.

## Reading a report

Each run writes under `<outputDir>/<variant>-<UUID>/`. Use `results.json` for nested diagnostics, `results.csv` for summaries and `case-NN.json` for individual cases. Inspect the run status, case status, `validForComparison`, `loadedEnabledWidgets`, `additionalEnabledModules` and `missingOrOffscreenWidgets` before comparing. An interrupted run may have an incomplete last case.

- [HudEffectsBenchmarkMixins](java/vorga/phazeclient/mixins/test/HudEffectsBenchmarkMixins.java) timestamps consecutive `MinecraftClient.render(Z)V` completions. The full application interval includes tick work, rendering, presentation and Fabric GameTest synchronization. There is no manual render loop, screenshot or GPU fence in the FPS sample. The reported FPS is `1000 / meanFrameMs`. Median, p95 and p99 interpolate at `(n-1)*p`. `hudEffectsMaxFrames` defaults to 1,000,000 intervals. Exhaustion fails the sample.
- [HudEffectsBenchmarkProbe](java/vorga/phazeclient/testsupport/HudEffectsBenchmarkProbe.java) records a separate diagnostic window. `successfulBatchCommits` counts successful closes, `batchCaptures` counts fresh compositions actually replayed by a completed frame, and `hudBlurWorldSnapshots` counts those carrying new world input. A borrowed texture counts as input too. Compare rates and interval percentiles. A target of 120 alone proves no throughput.
- `cpuWallTime` reports elapsed wall time in microseconds on the render thread. Sections overlap and include driver waits. Never sum nested sections or present them as GPU timings. `capturedGuiSubmissions` counts GUI submissions during capture. Inspect `calls` alongside `meanFrameUs` to distinguish cheaper work from skipped work.
- A recorded rectangle intersects the framebuffer. It can be obscured or partially clipped. Check `widgets[].fullyInsideFramebuffer`. In the world, combat, item, boss, title and server panels require their own data. The benchmark requires bounds for FPS, inventory, Keystrokes and Paper Doll. In chat every 2D panel must be present. Nametag uses a world-space path. Use `runHudBlurSmoke -PhudBlurOnly` and `runHudEditorSmoke -PhudEditorOnly -PhudEditorCallbacks` for pixel and input coverage. The matrix measures steady chat frames, not the latency of the first frame after opening chat.

## Preserved profiles

Omit `hudEngineScenes` to run the historical 18-file suite. This separate workload requires the original primary profiles and checksum manifest, distributed separately. Point `PHAZE_PROFILES` and `PHAZE_MANIFEST` at those inputs. The fixture verifies the complete pinned set even for a selected subset. It loads scratch copies via ConfigManager and checks the original hashes again after the run.

```powershell
$inputs = @("-PhudEffectsProfilesDir=$env:PHAZE_PROFILES", "-PhudEffectsManifest=$env:PHAZE_MANIFEST")
$out = Join-Path $env:TEMP 'phaze-hud-measurements'
.\gradlew.bat verifyHudEffectsBenchmarkData @inputs
.\gradlew.bat runHudEffectsBench -PhudEffectsBenchOnly @inputs "-PhudEffectsOutputDir=$out" -PhudEffectsVariant=before '-PhudEffectsProfiles=blur_gradient_rounding_x3.Phaze'
```

Omit `hudEffectsProfiles` for all 18 cases. An explicit list uses exact comma-separated primary filenames with no spaces or duplicates. `hudEffectsOrderSeed` optionally shuffles the selected profiles. Use the same seed on both sides. The historical profiles enable 17 source widgets, use saved positions and scales, and exclude Paper Doll, FakeFPS, chat and non-widget modules. The profile with `tnt_countdown` records that override. Retired frequency settings in those files are ignored. The report lists the expected frequency and measured composition rate separately. Keep this series separate from the all-widget engine matrix.

## Porting checks

The dedicated Loom run validates the generated test manifest and requires the single [HudEffectsBenchmarkClientTest](java/vorga/phazeclient/implement/features/modules/hud/HudEffectsBenchmarkClientTest.java) entrypoint and [benchmark mixins](resources/phaze-hud-effects-benchmark.mixins.json). Keep both out of the production manifest. Check the mapped render descriptor, `BatchedHudBuffer.openCapture(long)`, `HudBuffer.openCapture()`, `HudCapture.close(boolean)`, batch replay, world-input callback and the layout adapter when changing Minecraft versions. A missing preparation callback must fail a blur scene. Recheck [HudEffectsBenchmarkData](java/vorga/phazeclient/testsupport/HudEffectsBenchmarkData.java) when changing report fields or percentile calculations.
