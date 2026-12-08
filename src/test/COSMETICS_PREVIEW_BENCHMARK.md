# Cosmetics preview benchmark

Run on Java 21 from the repository root:

```powershell
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.11.10-hotspot'
.\gradlew.bat runGuiBench -PcosmeticsPreviewOnly -PcosmeticsPreviewBenchmark --console=plain
```

This launches a separate Fabric client test directory, creates a seeded creative world,
and measures the normal client render loop at 1920×1080, GUI scale 2, view distance 2,
with VSync disabled and the maximum FPS option set to its unlimited value (260).
The window receives focus before each scene; AFK throttling is disabled in this test profile.

Scenes run in this order: ordinary module menu, cosmetics with zero wing motion,
cosmetics with wing motion 5.5°, ordinary module menu, animated cosmetics again.
Each scene gets three seconds of warmup and six seconds of sampling. Zero wing motion
still includes the player's normal idle animation. Only the Wimgs cosmetic is selected.
Keep other GPU workloads and client instances closed during comparisons.

Outputs in `build/gui-bench-client-test/`:

- `cosmetics-performance.json`: all raw frame intervals, mean/median/p95/p99 frame times,
  GPU identity, blur radius, focus/limiter status and cache counters.
- `cosmetics-performance.jfr`: JVM profile covering all scenes.

Frame intervals include game ticks, presentation, and Fabric GameTest coordination.
Do not equate the numbers with FPS on another PC or compare a scene affected by focus,
AFK throttling or test-thread stalls. Use repeated ordinary-menu scenes to detect changes
in background load. Counters include warmup: menu captures should settle to occasional
idle refreshes, while animated player rasters reuse the retained entity renderer.

Focus and limiter status alone do not establish a valid sample: the Fabric coordinator
can wait for the integrated server's next tick. If frame times suddenly alternate near
50 ms, inspect `jdk.ThreadPark` in the JFR. Render-thread waits in
`ThreadingImpl.enterPhase` alongside server waits in `MinecraftServer.waitForTasks`
identify that test synchronization overhead. Preserve the raw scene and exclude it
from speedup claims; do not silently trim its slow frames.

For functional checks, run without the benchmark property:

```powershell
.\gradlew.bat verifyCosmeticsPreviewCache verifyCosmeticsThumbnail runGuiBench -PcosmeticsPreviewOnly --console=plain
```

The player preview renders at 1.5 times its physical display size per axis, capped at
768 pixels on its longer edge. Linear downsampling smooths silhouettes and fine wing
details; the cached target is still updated only when the pose or appearance changes.

The client checks 128 unchanged frames, menu reuse with clipped catalog cards,
immediate rotation/equipment/appearance invalidation, the 768-pixel target limit,
resource invalidation, and close/reopen cleanup. It also writes screenshots for
Wimgs and Fluffy Wings in the test directory's `screenshots/` folder, including
the Fluffy Wings preview after resizing to 1920x1080 at GUI scale 2.

Thumbnail textures share one bounded cache across Fabric's temporary special-element
renderers. Fabric may close unused pool entries during another GUI flush; those closes
must not lose cached thumbnails or restart continuous captures of the static menu.
