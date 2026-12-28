package vorga.phazeclient.benchmark.world;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.VertexFormats;
import vorga.phazeclient.implement.features.modules.hud.InventoryHud;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.lang.reflect.Method;

public final class WorldRenderBenchmarkProbe {
    public static boolean badgeFixture, codeBadgeFixture;
    public static int depthFixture; // -1 before accessories, +1 after, 0 untouched
    public static int depthWrites;
    public static final int NONE = 0, PREDICTIONS = 1, INVENTORY = 2, SHULKER = 3, HIT_RANGE = 4;
    public static WorldRenderFrameSampler sampler;
    public static Runnable beforeTick;
    public static Runnable validateDiagnosticFrame;
    public static boolean installed;
    public static boolean forceVanillaInventory;
    public static boolean hitboxCase;
    public static boolean hitRangeCase, inventoryCase;
    public static boolean diagnostic;
    public static int scope;
    public static int predictionCalls, predictionBuffers, predictionVertices;
    public static int predictionTrails, predictionMarkers;
    public static int timers, names, backdropDraws, backdropVertices;
    public static int circleBuffers, circleVertices, cachedHudBlits;
    public static int inventoryCalls, inventoryItems, shulkerCalls, shulkerItems, guiItems, dollElements;
    private static final int[] circles = new int[128], hitboxes = new int[128], rendered = new int[128];
    private static int circleCount, hitboxCount, renderedCount;
    private static int[] expectedIds = new int[0];
    private static final Map<String, long[]> ranges = new LinkedHashMap<>();
    private static int diagnosticFrames, invalidFrames;
    private static String firstFailure;
    private static final Map<Object, Integer> states = new IdentityHashMap<>();
    private static Method publicSetEnabled, publicReset, publicSnapshot;
    private static boolean publicProofEnabled;
    private static int[] lastPublicHitboxIds = new int[0];
    private static Method inventoryPasses, inventorySubmitted, inventoryResolved;
    private static long beforePasses, beforeSubmitted, beforeResolved;
    private static long frameContentPasses, frameSubmitted, frameResolved;
    private static long totalContentPasses, totalSubmitted, totalResolved, inventoryDisplayFrames, inventoryContentFrames;

    public static void initializePublicHitboxProof() {
        try {
            Class<?> type = Class.forName("vorga.phazeclient.util.HitboxRenderStats");
            publicSetEnabled = type.getMethod("setEnabled", boolean.class);
            publicReset = type.getMethod("reset"); publicSnapshot = type.getMethod("snapshot");
            invoke(publicSetEnabled, null, false);
        } catch (ClassNotFoundException baselineWithoutCounter) {
            publicSetEnabled = publicReset = publicSnapshot = null;
        } catch (ReflectiveOperationException failure) { throw new AssertionError("HitboxRenderStats public API drift", failure); }
    }

    public static void initializeInventoryProof() {
        try {
            inventoryPasses = InventoryHud.class.getMethod("getItemRenderPasses");
            inventorySubmitted = InventoryHud.class.getMethod("getSubmittedItems");
            inventoryResolved = InventoryHud.class.getMethod("getResolvedItemModels");
        } catch (NoSuchMethodException historicalBaseline) {
            inventoryPasses = inventorySubmitted = inventoryResolved = null;
        }
    }

    private WorldRenderBenchmarkProbe() { }

    public static void arm(WorldRenderFrameSampler value, int[] ids) {
        sampler = value;
        expectedIds = ids.clone();
        diagnosticFrames = invalidFrames = 0;
        firstFailure = null;
        ranges.clear();
        lastPublicHitboxIds = new int[0];
        totalContentPasses = totalSubmitted = totalResolved = inventoryDisplayFrames = inventoryContentFrames = 0;
    }

    public static void frameStart() {
        installed = true;
        if (sampler == null) return;
        sampler.frameStart(System.nanoTime());
        diagnostic = sampler.phase() == WorldRenderFrameSampler.Phase.DIAGNOSTICS;
        boolean enablePublicProof = diagnostic && hitboxCase && publicSetEnabled != null;
        if (enablePublicProof != publicProofEnabled) {
            invoke(publicSetEnabled, null, enablePublicProof);
            publicProofEnabled = enablePublicProof;
        }
        if (publicProofEnabled) invoke(publicReset, null);
        scope = NONE;
        if (!diagnostic) return;
        if (inventoryCase && inventoryPasses != null) {
            beforePasses = number(inventoryPasses); beforeSubmitted = number(inventorySubmitted); beforeResolved = number(inventoryResolved);
        }
        predictionCalls = predictionBuffers = predictionVertices = 0;
        predictionTrails = predictionMarkers = 0;
        inventoryCalls = inventoryItems = shulkerCalls = shulkerItems = guiItems = dollElements = 0;
        timers = names = backdropDraws = backdropVertices = 0;
        circleCount = hitboxCount = renderedCount = 0;
        circleBuffers = circleVertices = cachedHudBlits = 0;
        states.clear();
    }

    public static void frameEnd(MinecraftClient client) {
        if (!diagnostic) return;
        diagnosticFrames++;
        metric("timers", timers); metric("names", names);
        metric("backdropDraws", backdropDraws); metric("backdropVertices", backdropVertices);
        metric("circles", circleCount); metric("hitboxes", hitboxCount); metric("renderedFixtures", renderedCount);
        metric("predictionCalls", predictionCalls); metric("predictionBuffers", predictionBuffers);
        metric("predictionVertices", predictionVertices); metric("inventoryCalls", inventoryCalls);
        metric("predictionTrails", predictionTrails); metric("predictionMarkers", predictionMarkers);
        metric("circleBuffers", circleBuffers); metric("circleVertices", circleVertices);
        metric("inventoryItems", inventoryItems); metric("shulkerCalls", shulkerCalls);
        metric("shulkerItems", shulkerItems); metric("guiItems", guiItems); metric("dollElements", dollElements);
        try {
            if (inventoryCase) {
                frameContentPasses = inventoryPasses == null ? inventoryCalls : number(inventoryPasses) - beforePasses;
                frameSubmitted = inventoryPasses == null ? inventoryItems : number(inventorySubmitted) - beforeSubmitted;
                frameResolved = inventoryPasses == null ? -1 : number(inventoryResolved) - beforeResolved;
                totalContentPasses += frameContentPasses; totalSubmitted += frameSubmitted;
                if (frameResolved >= 0) totalResolved += frameResolved;
                if (frameContentPasses > 0) inventoryContentFrames++;
                if (frameContentPasses > 0 || cachedHudBlits > 0) inventoryDisplayFrames++;
                metric("inventoryContentPasses", frameContentPasses); metric("inventorySubmittedDelta", frameSubmitted);
                if (frameResolved >= 0) metric("inventoryResolvedDelta", frameResolved);
                metric("inventoryCachedBlits", cachedHudBlits);
            }
            if (publicProofEnabled) validatePublicHitboxes();
            if (validateDiagnosticFrame != null) validateDiagnosticFrame.run();
        } catch (AssertionError error) {
            invalidFrames++;
            if (firstFailure == null) firstFailure = error.getMessage();
        }
    }

    public static void stop() {
        if (publicSetEnabled != null) invoke(publicSetEnabled, null, false);
        publicProofEnabled = false; hitboxCase = false;
        hitRangeCase = inventoryCase = false;
        sampler = null; beforeTick = null; validateDiagnosticFrame = null;
        diagnostic = false; scope = NONE; expectedIds = new int[0];
        forceVanillaInventory = false; states.clear();
    }

    public static void tick() { if (beforeTick != null) beforeTick.run(); }
    public static void circle(int id) {
        if (!diagnostic || !hitRangeCase) return;
        if (circleCount == circles.length) throw new AssertionError("extra circle output");
        circles[circleCount++] = id;
    }
    public static void submittedWorldBuffer(BuiltBuffer buffer) {
        if (!diagnostic || buffer == null) return;
        int vertices = buffer.getDrawParameters().vertexCount();
        if (scope == PREDICTIONS) { predictionBuffers++; predictionVertices += vertices; }
        if (scope == HIT_RANGE && buffer.getDrawParameters().format() == VertexFormats.POSITION_COLOR) {
            circleBuffers++; circleVertices += vertices;
        }
    }
    public static void hitbox(int id) {
        if (!diagnostic) return;
        if (hitboxCount == hitboxes.length) throw new AssertionError("unexpected extra native primary boxes");
        hitboxes[hitboxCount++] = id;
    }
    public static void rendered(int id) { if (diagnostic && expected(id)) renderedCount = unique(rendered, renderedCount, id); }
    public static void extracted(int id, Object state) { if (diagnostic && expected(id)) states.put(state, id); }
    public static void renderedState(Object state) {
        if (!diagnostic) return;
        Integer id = states.get(state);
        if (id != null) rendered(id);
    }
    public static int circles() { return circleCount; }
    public static int hitboxes() { return hitboxCount; }
    public static int rendered() { return renderedCount; }

    public static void requireExactHitboxIds() {
        int[] actual = Arrays.copyOf(hitboxes, hitboxCount), expected = expectedIds.clone();
        Arrays.sort(actual); Arrays.sort(expected);
        if (!Arrays.equals(actual, expected)) throw new AssertionError("native primary hitbox IDs/counts differ from exact workload");
    }

    public static void requireExactCircleIds() {
        int[] actual = Arrays.copyOf(circles, circleCount), expected = expectedIds.clone();
        Arrays.sort(actual); Arrays.sort(expected);
        if (!Arrays.equals(actual, expected)) throw new AssertionError("circle IDs/counts differ from exact remote-player workload");
    }

    public static void requireInventoryFrame(boolean full) {
        if (frameContentPasses < 0 || frameSubmitted != (full ? 27 : 0) * frameContentPasses
                || frameSubmitted != inventoryItems) throw new AssertionError("InventoryHud successful submissions/content-pass mismatch");
        if (inventoryPasses != null && frameResolved != (full ? 9 : 0) * frameContentPasses) {
            throw new AssertionError("InventoryHud resolved models must be 9/full content pass or 0/empty content pass");
        }
        if (frameContentPasses == 0 && cachedHudBlits == 0) throw new AssertionError("InventoryHud neither refreshed nor displayed its cached content");
    }

    private static long number(Method method) { return ((Number) invoke(method, null)).longValue(); }

    private static void validatePublicHitboxes() {
        Object proof = invoke(publicSnapshot, null);
        try {
            Class<?> type = proof.getClass();
            lastPublicHitboxIds = (int[]) invoke(type.getMethod("entityIds"), proof);
            int main = (Integer) invoke(type.getMethod("mainBoxes"), proof);
            int styles = (Integer) invoke(type.getMethod("customStyles"), proof);
            int highlighted = (Integer) invoke(type.getMethod("highlightedBoxes"), proof);
            metric("publicMainBoxes", main); metric("publicCustomStyles", styles); metric("publicHighlightedBoxes", highlighted);
            int[] actual = lastPublicHitboxIds.clone(), expected = expectedIds.clone();
            Arrays.sort(actual); Arrays.sort(expected);
            if (main != expected.length || styles != expected.length || highlighted != 0 || !Arrays.equals(actual, expected)) {
                throw new AssertionError("HitboxRenderStats exact IDs/mainBoxes/customStyles/highlightedBoxes mismatch");
            }
        } catch (NoSuchMethodException failure) { throw new AssertionError("HitboxRenderStats.Snapshot API drift", failure); }
    }

    private static Object invoke(Method method, Object owner, Object... args) {
        try { return method.invoke(owner, args); }
        catch (ReflectiveOperationException failure) { throw new AssertionError("diagnostic public proof invocation failed", failure); }
    }

    private static boolean expected(int id) {
        for (int value : expectedIds) if (value == id) return true;
        return false;
    }
    private static int unique(int[] values, int count, int id) {
        for (int i = 0; i < count; i++) if (values[i] == id) return count;
        if (count == values.length) throw new AssertionError("proof entity capacity exceeded");
        values[count] = id;
        return count + 1;
    }
    private static void metric(String key, long value) {
        long[] range = ranges.computeIfAbsent(key, ignored -> new long[]{value, value, 0});
        range[0] = Math.min(range[0], value); range[1] = Math.max(range[1], value); range[2] += value;
    }

    public static Map<String, Object> snapshot() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("frames", diagnosticFrames); result.put("invalidFrames", invalidFrames);
        result.put("firstFailure", firstFailure);
        result.put("expectedEntityIds", expectedIds.clone());
        Map<String, Object> metrics = new LinkedHashMap<>();
        ranges.forEach((key, value) -> metrics.put(key, Map.of("min", value[0], "max", value[1],
                "mean", value[2] / (double) Math.max(1, diagnosticFrames))));
        result.put("metrics", metrics);
        result.put("lastCircleIds", Arrays.copyOf(circles, circleCount));
        result.put("lastHitboxIds", Arrays.copyOf(hitboxes, hitboxCount));
        result.put("lastRenderedFixtureIds", Arrays.copyOf(rendered, renderedCount));
        result.put("publicHitboxCounterAvailable", publicSnapshot != null);
        result.put("lastPublicHitboxIds", lastPublicHitboxIds.clone());
        result.put("inventoryPublicCountersAvailable", inventoryPasses != null);
        if (inventoryCase) {
            result.put("inventoryDisplayFrames", inventoryDisplayFrames); result.put("inventoryContentFrames", inventoryContentFrames);
            result.put("inventoryContentPasses", totalContentPasses); result.put("inventorySubmittedItems", totalSubmitted);
            result.put("inventoryResolvedModels", inventoryPasses == null ? null : totalResolved);
        }
        return result;
    }

    public static void requireValid() {
        if (diagnosticFrames == 0) throw new AssertionError("no normal-loop diagnostic frames; mixins missing?");
        if (invalidFrames != 0) throw new AssertionError("invalid diagnostic frames=" + invalidFrames + ": " + firstFailure);
        if (inventoryCase && (totalContentPasses == 0 || inventoryDisplayFrames != diagnosticFrames)) {
            throw new AssertionError("InventoryHud proof needs content passes and a displayed panel on every diagnostic frame");
        }
    }
}
