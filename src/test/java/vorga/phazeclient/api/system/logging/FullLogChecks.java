package vorga.phazeclient.api.system.logging;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Real disk round trips and JVM verification of transformed methods, without a game/window. */
public final class FullLogChecks {
    private static final String SOURCE = "vorga.phazeclient.mixins.LogProbeFixture";
    private static final String FEATURE = "vorga/phazeclient/implement/features/modules/other/HitColor";
    private static final String CALLED_FEATURE = "vorga/phazeclient/implement/features/modules/other/FullLogProbeFeature";

    public static void main(String[] args) throws Exception {
        Path sandbox = Files.createTempDirectory("phaze-full-log-check-");
        try {
            classLoadingMonitor();
            disabledProbes();
            mixinTargets();
            preference(sandbox.resolve("preference"));
            settingValues();
            idleShutdown(sandbox.resolve("idle-shutdown"));
            asynchronousOpen(sandbox.resolve("async-open"));
            asynchronousShutdown(sandbox.resolve("async-shutdown"));
            asynchronousRestart(sandbox.resolve("async-restart"));
            concurrentRestart(sandbox.resolve("concurrent-restart"));
            rotation(sandbox.resolve("rotation"));
            retention(sandbox.resolve("retention"));
            concurrentRetention(sandbox.resolve("concurrent-retention"));
            backpressure(sandbox.resolve("backpressure"));
            traceAndTransform(sandbox.resolve("trace"));
            summaryVolume(sandbox.resolve("volume"));
            aggregationLimit(sandbox.resolve("aggregation"));
            numericCounters(sandbox.resolve("numeric"));
            pendingCallbacks();
            dictionaries(sandbox.resolve("dictionaries"));
            dictionaryGrowth(sandbox.resolve("dictionary-growth"));
            check(!FullLogGui.isPhazeTarget(new Object()), "Foreign/vanilla UI is not a Phaze GUI target");
            System.out.println("Full log checks passed: class-loading lock independence, disabled probes, 1.21.11 selectors/callbacks, saved preference, setting values, async open/stop/restart, 20 live restart cycles, idle wakeup, rotation/UTF-8, cross-session/concurrent retention, queue/backpressure, 512-record aggregation, feature gates, JVM bytecode, caught/thrown stacks, exact concurrent counters, pending callbacks, per-part/growing dictionaries");
        } finally {
            FullLog.stop();
            try (var paths = Files.walk(sandbox)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }

    private static void classLoadingMonitor() throws Exception {
        check(!FullLog.isEnabled(), "Class-loading test starts without a logger");
        var finished = new CountDownLatch(1);
        var failure = new AtomicReference<Throwable>();
        Thread transformer = new Thread(() -> {
            try { FullLog.mixinSetup("APPLIED_OK class-loading-lock fixture"); }
            catch (Throwable error) { failure.set(error); }
            finally { finished.countDown(); }
        }, "full-log-transformer-lock-check");
        boolean independent;
        synchronized (FullLog.class) {
            transformer.start();
            independent = finished.await(2, TimeUnit.SECONDS);
        }
        transformer.join(2000);
        check(independent, "Mixin setup must not wait for the lifecycle/summary monitor");
        check(failure.get() == null, "Mixin setup is safe during concurrent class loading");
    }

    private static void disabledProbes() throws Exception {
        int id = FullLog.registerProbe("OffFixture", "render()V", "");
        var finished = new CountDownLatch(1);
        Thread producer = new Thread(() -> {
            FullLog.probe(id, FullLogCounters.ENTER);
            FullLog.probeError(null, id);
            finished.countDown();
        });
        boolean independent;
        synchronized (FullLog.class) {
            synchronized (FullLogCounters.class) {
                producer.start();
                independent = finished.await(2, TimeUnit.SECONDS);
            }
        }
        producer.join(2000);
        check(independent, "Disabled numeric probes never acquire lifecycle/registration locks");
        var bean = java.lang.management.ManagementFactory.getThreadMXBean();
        if (bean instanceof com.sun.management.ThreadMXBean allocation && allocation.isThreadAllocatedMemorySupported()) {
            allocation.setThreadAllocatedMemoryEnabled(true);
            long thread = Thread.currentThread().threadId();
            for (int sample = 0; sample < 3; sample++) disabledLoop(id);
            // Class loading/OSR and the management bean itself may allocate once.
            // Measure the warmed loop, not that one-time VM initialization.
            long bytes = Long.MAX_VALUE;
            for (int sample = 0; sample < 3; sample++) {
                long before = allocation.getThreadAllocatedBytes(thread);
                disabledLoop(id);
                bytes = Math.min(bytes, allocation.getThreadAllocatedBytes(thread) - before);
            }
            check(bytes <= 1024, "Disabled probes allocate no per-call objects: " + bytes);
            System.out.println("Disabled 200000 numeric probes: " + bytes + " allocated bytes");
        }
    }

    private static void disabledLoop(int id) {
        for (int index = 0; index < 200_000; index++) FullLog.probe(id, FullLogCounters.ENTER);
    }

    /** Check actual named 1.21.11 bytecode, without initializing any Minecraft class. */
    private static void mixinTargets() throws Exception {
        int checked = 0;
        for (String suffix : List.of("Client", "Input", "Mouse", "Connection", "Interaction", "Crosshair", "Gui", "Hud")) {
            ClassNode mixin = bytecode("vorga/phazeclient/mixins/FullLogging" + suffix + "Mixin");
            AnnotationNode definition = annotation(mixin.visibleAnnotations, mixin.invisibleAnnotations, "Lorg/spongepowered/asm/mixin/Mixin;");
            check(definition != null, "Mixin definition exists: " + mixin.name);
            List<ClassNode> targets = new ArrayList<>();
            for (Object value : annotationList(definition, "value")) targets.add(bytecode(((Type) value).getInternalName()));
            for (Object value : annotationList(definition, "targets")) targets.add(bytecode(value.toString().replace('.', '/')));
            for (MethodNode handler : mixin.methods) {
                AnnotationNode injection = annotation(handler.visibleAnnotations, handler.invisibleAnnotations, "Lorg/spongepowered/asm/mixin/injection/Inject;");
                if (injection == null) continue;
                boolean optional = Integer.valueOf(0).equals(annotationValue(injection, "require"));
                for (Object selectorValue : annotationList(injection, "method")) {
                    String selector = selectorValue.toString();
                    int separator = selector.indexOf('(');
                    String name = separator < 0 ? selector : selector.substring(0, separator);
                    String descriptor = separator < 0 ? null : selector.substring(separator);
                    int matches = 0;
                    for (ClassNode target : targets) {
                        var selected = target.methods.stream().filter(method -> method.name.equals(name)
                                && (descriptor == null || method.desc.equals(descriptor))).toList();
                        if (!optional) check(!selected.isEmpty(), mixin.name + " selector must exist on " + target.name + ": " + selector);
                        for (MethodNode host : selected) {
                            matches++;
                            checked++;
                            Type[] captured = Type.getArgumentTypes(handler.desc);
                            Type[] arguments = Type.getArgumentTypes(host.desc);
                            check(captured.length == 1 || captured.length == arguments.length + 1, "Callback arity: " + mixin.name + '#' + handler.name);
                            if (captured.length != 1) for (int index = 0; index < arguments.length; index++)
                                check(captured[index].equals(arguments[index]), "Callback argument " + index + ": " + target.name + '#' + selector);
                            String callback = Type.getReturnType(host.desc).equals(Type.VOID_TYPE) ? "CallbackInfo" : "CallbackInfoReturnable";
                            check(captured[captured.length - 1].getClassName().equals("org.spongepowered.asm.mixin.injection.callback." + callback), "Callback result: " + selector);
                            check((host.access & Opcodes.ACC_STATIC) == (handler.access & Opcodes.ACC_STATIC), "Callback staticness: " + selector);
                        }
                    }
                    check(matches != 0, "Even an optional multi-target selector must match an owned declared method: " + mixin.name + '#' + selector);
                }
            }
        }
        // These are the render descriptors used by existing mixins that the plugin instruments.
        check(bytecode("net/minecraft/client/gui/hud/InGameHud").methods.stream().anyMatch(method -> method.name.equals("render")
                && method.desc.equals("(Lnet/minecraft/client/gui/DrawContext;Lnet/minecraft/client/render/RenderTickCounter;)V")), "1.21.11 HUD render descriptor");
        check(bytecode("net/minecraft/client/render/GameRenderer").methods.stream().anyMatch(method -> method.name.equals("render")
                && method.desc.equals("(Lnet/minecraft/client/render/RenderTickCounter;Z)V")), "1.21.11 game render descriptor");
        System.out.println("FullLogging 1.21.11 bytecode audit: " + checked + " selector/callback matches; 2 render descriptors");
    }

    private static ClassNode bytecode(String name) throws Exception {
        try (InputStream input = FullLogChecks.class.getClassLoader().getResourceAsStream(name + ".class")) {
            check(input != null, "Bytecode must be available: " + name);
            ClassNode node = new ClassNode();
            new ClassReader(input).accept(node, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            return node;
        }
    }

    private static AnnotationNode annotation(List<AnnotationNode> visible, List<AnnotationNode> invisible, String descriptor) {
        for (List<AnnotationNode> values : java.util.Arrays.asList(visible, invisible))
            if (values != null) for (AnnotationNode value : values) if (value.desc.equals(descriptor)) return value;
        return null;
    }

    private static Object annotationValue(AnnotationNode annotation, String name) {
        if (annotation.values != null) for (int index = 0; index + 1 < annotation.values.size(); index += 2)
            if (name.equals(annotation.values.get(index))) return annotation.values.get(index + 1);
        return null;
    }

    private static List<?> annotationList(AnnotationNode annotation, String name) {
        Object value = annotationValue(annotation, name);
        return value == null ? List.of() : value instanceof List<?> values ? values : List.of(value);
    }

    private static void preference(Path game) throws Exception {
        check(!FullLogBootstrap.savedPreference(game), "Logging defaults off");
        Path file = game.resolve("Phaze/configs/default.Phaze");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "{\"modules\":{\"themes\":{\"settings\":{\"Full Logs\":true}}}}");
        check(FullLogBootstrap.savedPreference(game), "Read the persistent themes/Full Logs key");
        Files.move(file, file.resolveSibling("default.Phaze.bak"));
        Files.writeString(file, "broken JSON");
        check(FullLogBootstrap.savedPreference(game), "Match config manager backup recovery");
        Path pointer = game.resolve("Phaze/files/current_config.json");
        Files.createDirectories(pointer.getParent());
        Files.writeString(pointer, "{\"current_config\":\"../outside\"}");
        check(!FullLogBootstrap.savedPreference(game), "Do not read outside configs");
        Files.writeString(pointer, "{\"current_config\":\"selected\"}");
        Files.writeString(file.resolveSibling("selected.Phaze"), "{\"modules\":{\"themes\":{\"settings\":{\"Full Logs\":false}}}}");
        check(!FullLogBootstrap.savedPreference(game), "Selected profile takes precedence over default backup");
    }

    private static void settingValues() {
        var group = new vorga.phazeclient.api.feature.module.setting.implement.GroupSetting("group", "");
        check(FullLogRuntime.settingValue(group.setValue(false)).equals("value=false"), "Group disabled state");
        check(FullLogRuntime.settingValue(group.setValue(true)).equals("value=true"), "Group enabled state");
        var colors = new vorga.phazeclient.api.feature.module.setting.implement.MultiColorSetting("colors", "")
                .colors("first", "second").defaultColors(11, 22);
        check(FullLogRuntime.settingValue(colors).equals("[11, 22]"), "All multi-color values");
        var item = new vorga.phazeclient.api.feature.module.setting.implement.ItemPickerSetting("item", "", 0xFF123456);
        check(FullLogRuntime.settingValue(item).contains("color=#FF123456"), "Item picker color");
    }

    private static void idleShutdown(Path directory) throws Exception {
        FullLogWriter writer = new FullLogWriter(directory);
        writer.append("before-idle-stop\n", true);
        var workerField = FullLogWriter.class.getDeclaredField("worker");
        workerField.setAccessible(true);
        Thread worker = (Thread) workerField.get(writer);
        long deadline = System.nanoTime() + 2_000_000_000L;
        while (worker.getState() != Thread.State.TIMED_WAITING && System.nanoTime() < deadline) Thread.sleep(1);
        check(worker.getState() == Thread.State.TIMED_WAITING, "Writer reaches idle queue wait");
        long started = System.nanoTime();
        writer.close();
        long elapsed = (System.nanoTime() - started) / 1_000_000L;
        check(elapsed < 500, "Idle close wakes immediately: " + elapsed + " ms");
        check(readLogs(directory).contains("before-idle-stop"), "Wakeup preserves queued records");
        System.out.println("Idle full log writer close: " + elapsed + " ms");
    }

    private static void asynchronousOpen(Path directory) throws Exception {
        var field = FullLogWriter.class.getDeclaredField("OPEN_PARTS");
        field.setAccessible(true);
        FullLogWriter writer;
        synchronized (field.get(null)) {
            long started = System.nanoTime();
            writer = new FullLogWriter(directory);
            check(System.nanoTime() - started < 250_000_000L, "Enable never waits for the disk-worker retention lock");
            writer.append("queued-before-file-open\n", true);
            writer.requestClose();
        }
        writer.close();
        check(readLogs(directory).contains("queued-before-file-open"), "Disable before async file open still drains");
    }

    private static void asynchronousShutdown(Path directory) throws Exception {
        var writing = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        String dictionary = "[MIXIN_IDS] BEGIN\n1 - SlowDiskMixin\n[MIXIN_IDS] END\n";
        FullLogWriter writer = new FullLogWriter(directory, () -> {
            writing.countDown();
            try {
                if (!release.await(5, TimeUnit.SECONDS)) throw new AssertionError("Slow disk fixture was not released");
            } catch (InterruptedException error) { throw new AssertionError(error); }
            return dictionary;
        });
        try {
            writer.append("last-record-before-toggle\n", true);
            check(writing.await(2, TimeUnit.SECONDS), "Writer starts simulated slow disk operation");
            long started = System.nanoTime();
            writer.requestClose();
            check(System.nanoTime() - started < 250_000_000L, "Shutdown request never waits for disk I/O");
            check(!writer.isHealthy() && !writer.isClosed(), "Stop rejects new records while old writer drains");
        } finally { release.countDown(); writer.close(); }
        String text = readLogs(directory);
        check(text.contains("last-record-before-toggle") && text.endsWith(dictionary), "Async drain preserves final record/footer");
    }

    private static void asynchronousRestart(Path directory) throws Exception {
        int id = FullLog.registerProbe("AsyncRestartFixture", "render()V", "");
        int source = FullLogCounters.sourceId(id);
        FullLog.start(directory);
        FullLog.event("OLD_SESSION_FINAL", "before-toggle");
        for (int index = 0; index < 100; index++) {
            FullLog.probe(id, FullLogCounters.ENTER);
            FullLog.probe(id, FullLogCounters.RETURN_OK);
        }
        FullLog.stopAsync();
        check(!FullLog.isEnabled(), "Async stop disables immediately");
        FullLog.event("AFTER_DISABLE", "must-not-be-recorded");
        FullLog.start(directory);
        FullLog.event("NEW_SESSION", "after-immediate-restart");
        FullLog.probe(id, FullLogCounters.ENTER);
        FullLog.probe(id, FullLogCounters.RETURN_OK);
        FullLog.stop();
        String text = readLogs(directory);
        check(text.contains("OLD_SESSION_FINAL") && text.contains("NEW_SESSION"), "Both sessions drain");
        check(text.contains("mixin=" + source + " calls=100 RETURN_OK=100") && text.contains("mixin=" + source + " calls=1 RETURN_OK=1"), "Session counters stay separate");
        check(!text.contains("AFTER_DISABLE"), "Detached session stays disabled");
        try (var files = Files.list(directory)) {
            var parts = files.toList();
            check(parts.size() == 2, "Exactly one part per restarted session");
            for (Path part : parts) check(Files.readString(part).endsWith("[MIXIN_IDS] END\n"), "Every session ends with dictionary");
        }
    }

    private static void rotation(Path directory) throws Exception {
        FullLogWriter writer = new FullLogWriter(directory, 160, 2048);
        for (int index = 0; index < 120; index++) writer.append("record=" + index + " Полные логи\n", false);
        writer.append("FINAL_ERROR\n", true);
        writer.close();
        String text = readLogs(directory);
        for (int index = 0; index < 120; index++) check(text.contains("record=" + index + " Полные логи\n"), "Missing drained record " + index);
        check(text.endsWith("FINAL_ERROR\n"), "Final error drains");
        try (var files = Files.list(directory)) { check(files.count() > 1, "Rotation does not overwrite/truncate"); }
    }

    private static void concurrentRestart(Path directory) throws Exception {
        int id = FullLog.registerProbe("LiveRestartFixture", "render()V", "");
        var running = new java.util.concurrent.atomic.AtomicBoolean(true);
        var failure = new AtomicReference<Throwable>();
        var threads = new ArrayList<Thread>();
        FullLog.start(directory);
        try {
            for (int index = 0; index < 4; index++) {
                Thread producer = new Thread(() -> {
                    try {
                        while (running.get()) {
                            FullLog.probe(id, FullLogCounters.EXPECTED);
                            FullLog.probe(id, FullLogCounters.ENTER);
                            FullLog.probe(id, FullLogCounters.RETURN_OK);
                            Thread.yield();
                        }
                    } catch (Throwable error) { failure.compareAndSet(null, error); }
                }, "live-restart-" + index);
                threads.add(producer);
                producer.start();
            }
            for (int cycle = 0; cycle < 20; cycle++) {
                FullLog.stopAsync();
                check(!FullLog.isEnabled(), "Concurrent disable detaches immediately");
                FullLog.start(directory);
                FullLog.flushNow();
            }
        } finally {
            running.set(false);
            for (Thread thread : threads) thread.join(5000);
            FullLog.event("CONCURRENT_RESTART_FINAL", "survived");
            FullLog.stop();
        }
        check(threads.stream().noneMatch(Thread::isAlive) && failure.get() == null, "Live producers survive concurrent stop/restart: " + failure.get());
        String text = readLogs(directory);
        check(text.contains("[CONCURRENT_RESTART_FINAL] survived"), "Newest live-restart session drains");
        check(!text.contains("EXPECTED_CALLBACK_NOT_CALLED"), "Session boundaries cannot invent a stale callback timeout");
        try (var files = Files.list(directory)) { check(files.count() <= 16, "Default retention converges after concurrent restarts"); }
    }

    private static void retention(Path directory) throws Exception {
        Files.createDirectories(directory);
        Path old = directory.resolve("full-previous-session-000.log");
        Files.writeString(old, "preserve-existing-session");
        FullLogWriter writer = new FullLogWriter(directory, 96, 64, 3);
        for (int index = 0; index < 30; index++) writer.append("retention-record=" + index + "\n", false);
        writer.close();
        try (var files = Files.list(directory)) { check(files.count() == 4, "Three managed parts plus untouched legacy session"); }
        check(Files.readString(old).equals("preserve-existing-session"), "Preserve existing user logs");
        check(readLogs(directory).contains("retention-record=29"), "Retain latest record");
        FullLogWriter next = new FullLogWriter(directory, 96, 64, 3);
        for (int index = 0; index < 12; index++) next.append("next-session-record=" + index + "\n", false);
        next.close();
        try (var files = Files.list(directory)) { check(files.count() == 4, "Retention spans restarts"); }
        check(readLogs(directory).contains("next-session-record=11") && Files.exists(old), "Latest session and legacy survive");
    }

    private static void concurrentRetention(Path directory) throws Exception {
        List<FullLogWriter> writers = new ArrayList<>();
        for (int session = 0; session < 6; session++) {
            FullLogWriter writer = new FullLogWriter(directory, 128, 256, 3);
            writers.add(writer);
            for (int index = 0; index < 100; index++) writer.append("concurrent-retention-" + session + '-' + index + "\n", false);
            writer.requestClose();
        }
        for (FullLogWriter writer : writers) writer.close();
        try (var files = Files.list(directory)) { check(files.count() <= 3, "Concurrent draining sessions converge to retention bound"); }
        check(readLogs(directory).contains("concurrent-retention-"), "Concurrent retention keeps managed records");
    }

    private static void backpressure(Path directory) throws Exception {
        FullLogWriter writer = new FullLogWriter(directory, 1024 * 1024, 8);
        List<Thread> producers = new ArrayList<>();
        for (int producer = 0; producer < 4; producer++) {
            final int id = producer;
            Thread thread = new Thread(() -> {
                for (int index = 0; index < 10_000; index++) writer.append("burst-" + id + "-" + index + "\n", false);
            });
            producers.add(thread);
            thread.start();
        }
        for (Thread producer : producers) producer.join();
        writer.append("FINAL_PRIORITY_ERROR\n", true);
        writer.close();
        String text = readLogs(directory);
        long written = text.lines().filter(line -> line.startsWith("burst-")).count();
        var losses = java.util.regex.Pattern.compile("dropped=(\\d+)").matcher(text);
        long dropped = 0;
        while (losses.find()) dropped += Long.parseLong(losses.group(1));
        check(written + dropped == 40_000, "Every overloaded/concurrent queue loss is reported");
        check(text.endsWith("FINAL_PRIORITY_ERROR\n"), "Priority error survives full trace queue");
    }

    private static void traceAndTransform(Path directory) throws Exception {
        FullLog.mixinSetup("fixture setup history");
        FullLog.setFeatureStates(Map.of(FEATURE, false));
        FullLog.start(directory);
        check(!FullLog.shouldTrace(FEATURE), "Disabled feature is silent");
        FullLog.mixin(SOURCE, "disabledMarker", FEATURE, "ENTER");
        FullLog.featureCall(FEATURE, "disabledFeatureMarker", SOURCE, "RETURN_OK");
        check(FullLog.shouldTrace(""), "Core hooks still trace");
        FullLog.setFeatureState(FEATURE, true);
        FullLog.mixin(SOURCE, "enabledMarker", FEATURE, "ENTER");
        FullLog.mixin(SOURCE, "enabledMarker", FEATURE, "RETURN_OK");
        FullLog.featureCall(FEATURE, "enabledFeatureMarker", SOURCE, "RETURN_OK");
        String resource = "/" + ProbeFixture.class.getName().replace('.', '/') + ".class";
        ClassNode node = new ClassNode();
        try (InputStream input = FullLogChecks.class.getResourceAsStream(resource)) {
            if (input == null) throw new AssertionError("Fixture bytecode missing");
            new ClassReader(input).accept(node, 0);
        }
        int expected = 0;
        for (MethodNode method : node.methods) {
            if (method.name.startsWith("<") || method.name.equals("untouched") || method.name.equals("invokeNumber")) continue;
            AnnotationNode annotation = new AnnotationNode("Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;");
            annotation.values = new ArrayList<>(List.of("mixin", SOURCE));
            if (method.visibleAnnotations == null) method.visibleAnnotations = new ArrayList<>();
            method.visibleAnnotations.add(annotation);
            if (method.tryCatchBlocks != null && method.tryCatchBlocks.isEmpty()) method.tryCatchBlocks = null;
            expected++;
        }
        check(MixinLogTransformer.instrument(node, SOURCE) == expected, "Trace every merged method");
        check(MixinLogTransformer.instrument(node, SOURCE) == 0, "Do not instrument twice");
        check(MixinLogTransformer.instrument(node, "vorga.phazeclient.mixins.FullLoggingClientMixin") == 0, "Never instrument logger itself");
        check(node.methods.stream().filter(method -> method.name.equals("untouched")).noneMatch(method -> {
            for (var instruction : method.instructions) if (instruction instanceof MethodInsnNode call && call.owner.endsWith("/FullLog")) return true;
            return false;
        }), "Leave vanilla/other-mod methods unchanged");
        // No frame recomputation: exercise the exact stack-neutral transformer contract.
        ClassWriter bytes = new ClassWriter(0);
        node.accept(bytes);
        Class<?> fixture = new ClassLoader(FullLogChecks.class.getClassLoader()) {
            Class<?> define() { byte[] data = bytes.toByteArray(); return defineClass(null, data, 0, data.length); }
        }.define();
        FullLog.setFeatureState(CALLED_FEATURE, true);
        check(fixture.getMethod("feature", long.class).invoke(null, 10L).equals(15L), "Feature args and wide stack values preserved");
        check(fixture.getMethod("number", int.class).invoke(null, -5).equals(5), "Branch/int return preserved");
        check(fixture.getMethod("invokeNumber", int.class).invoke(null, -6).equals(6), "Expected probe preserves caller/result");
        check(fixture.getMethod("wide").invoke(null).equals(42L), "Long return preserved");
        check(fixture.getMethod("decimal").invoke(null).equals(1.25), "Double return preserved");
        check(fixture.getMethod("object").invoke(null).equals("okay"), "Reference return preserved");
        check(fixture.getMethod("caught").invoke(null).equals("caught"), "Existing catch handler preserved");
        try { fixture.getMethod("thrown").invoke(null); throw new AssertionError("Exception must propagate"); }
        catch (InvocationTargetException error) { check(error.getCause() instanceof IllegalStateException, "Exception type preserved"); }
        FullLog.flushNow();
        FullLog.setFeatureState(CALLED_FEATURE, false);
        FullLog.event("DISABLED_METHODS_BEGIN", "marker");
        check(fixture.getMethod("number", int.class).invoke(null, -7).equals(7), "Disabled helper still executes");
        check(fixture.getMethod("feature", long.class).invoke(null, 10L).equals(15L), "Disabled feature still executes");
        FullLog.flushNow();
        FullLog.event("DISABLED_METHODS_END", "marker");
        FullLog.error("CHECK_ERROR", new RuntimeException("outer", new IOExceptionFixture("nested")));
        FullLog.critical("CRASH_REPORT", "fixture-critical-report");
        FullLog.stop();
        FullLog.event("DISABLED", "must-not-be-written");
        String text = readLogs(directory);
        check(!text.contains("disabledMarker") && !text.contains("disabledFeatureMarker"), "Disabled successes are silent");
        check(text.contains("enabledMarker") && text.contains("enabledFeatureMarker"), "Active feature calls trace");
        check(text.contains("FEATURE_CALL] RETURN_OK FullLogProbeFeature#add"), "Transformed feature call emits success");
        String disabled = text.substring(text.indexOf("[DISABLED_METHODS_BEGIN]"), text.indexOf("[DISABLED_METHODS_END]"));
        check(!disabled.contains("[MIXIN_STATUS]") && !disabled.contains("[FEATURE_CALL]"), "Disabled helpers/feature methods silent");
        check(text.contains("fixture setup history"), "Replay setup history from before enable");
        check(text.contains("fixture-caught") && text.contains("fixture-thrown"), "Caught/thrown errors recorded");
        check(text.contains("Caused by:") && text.contains("nested"), "Nested error stack captured");
        check(text.contains("[ERROR]") && text.contains("[CRASH_REPORT] fixture-critical-report"), "Crash report has priority");
        check(!text.contains("must-not-be-written"), "Off means no writing");
        FullLog.start(directory);
        FullLog.event("REENABLED", "fresh session");
        FullLog.stop();
        check(readLogs(directory).contains("fresh session"), "Re-enable opens fresh session");
    }

    private static void summaryVolume(Path directory) throws Exception {
        check(FullLog.INTERVAL_MILLIS == 1000, "One-second summaries");
        FullLog.start(directory);
        long start = System.nanoTime();
        RuntimeException repeated = new RuntimeException("repeated-render-error");
        for (int index = 0; index < 100_000; index++) {
            FullLog.mixin("VolumeFixture", "render()V", "", "ENTER");
            FullLog.mixin("VolumeFixture", "render()V", "", "RETURN_OK");
            FullLog.event("PACKET_SEND", "packet=" + index);
            FullLog.error("REPEATED_ERROR", repeated);
        }
        FullLog.mixin("MissingFixture", "expectedHandler()V", "", "ENTER");
        FullLog.mixin("MissingFixture", "expectedHandler()V", "", "RETURN_OK");
        FullLog.mixinExpected("MissingFixture", "expectedHandler()V", "");
        FullLog.setFeatureState(FEATURE, true);
        FullLog.mixinExpected("DisabledMissingFixture", "expectedHandler()V", FEATURE);
        FullLog.setFeatureState(FEATURE, false);
        FullLog.publish("WARN", "SAME_LOGGER", "warning-before-error", false);
        FullLog.publish("ERROR", "SAME_LOGGER", "priority-error-after-warning", true);
        long now = System.nanoTime();
        FullLog.flushAt(now);
        FullLog.flushAt(now + 1_100_000_000L);
        FullLog.stop();
        long intervals = (System.nanoTime() - start) / 1_000_000_000L + 4;
        String log = readLogs(directory);
        int volume = FullLogCounters.sourceId(FullLog.registerProbe("VolumeFixture", "render()V", ""));
        int missing = FullLogCounters.sourceId(FullLog.registerProbe("MissingFixture", "expectedHandler()V", ""));
        int disabled = FullLogCounters.sourceId(FullLog.registerProbe("DisabledMissingFixture", "expectedHandler()V", FEATURE));
        check(log.lines().filter(line -> line.contains("mixin=" + volume + " ")).count() <= intervals, "100000 renders aggregate per interval");
        check(log.lines().filter(line -> line.contains("[PACKET_SEND]")).count() <= intervals, "100000 packets aggregate per interval");
        check(log.split("repeated-render-error", -1).length - 1 <= intervals, "Repeated errors keep one stack per interval");
        check(log.contains("status=ERROR mixin=" + missing + " ") && log.contains("EXPECTED_CALLBACK_NOT_CALLED"), "Past success cannot hide missing callback");
        check(!log.contains("mixin=" + disabled + " "), "No stale disabled watchdog error");
        check(log.contains("[ERROR] [main] [SAME_LOGGER] priority-error-after-warning"), "Warning cannot hide later severity");
        check(log.length() < intervals * 16_384, "High-frequency output size stays bounded");
        System.out.println("100000 render calls + packets + errors: " + log.getBytes(java.nio.charset.StandardCharsets.UTF_8).length + " log bytes");
    }

    private static void aggregationLimit(Path directory) throws Exception {
        FullLog.start(directory);
        // Suppress the scheduled collector for this deliberately full interval only.
        synchronized (FullLog.class) {
            for (int index = 0; index < 600; index++) FullLog.event("UNIQUE", "key-" + index, "value-" + index);
            FullLog.critical("PRIORITY", "survives-full-pending-buffer");
            FullLog.flushNow();
        }
        FullLog.stop();
        String text = readLogs(directory);
        check(text.lines().filter(line -> line.contains("[UNIQUE]")).count() < 512, "Pending interval is bounded at 512 including setup");
        check(text.contains("LOG_AGGREGATION_LIMIT") && text.contains("survives-full-pending-buffer"), "Suppression is explicit and important record evicts trace");
    }

    private static void numericCounters(Path directory) throws Exception {
        FullLog.setFeatureStates(Map.of(FEATURE, true));
        int id = FullLog.registerProbe("ConcurrentFixture", "render()V", "");
        int source = FullLogCounters.sourceId(id);
        check(FullLog.registerProbe("ConcurrentFixture", "render()V", "") == id, "Stable probe IDs");
        int disabled = FullLog.registerProbe("NumericDisabledFixture", "render()V", FEATURE);
        FullLog.start(directory);
        int producers = 4, count = 50_000;
        var failure = new AtomicReference<Throwable>();
        var threads = new ArrayList<Thread>();
        for (int thread = 0; thread < producers; thread++) {
            Thread producer = new Thread(() -> {
                try {
                    for (int index = 0; index < count; index++) {
                        FullLog.probe(id, FullLogCounters.EXPECTED);
                        FullLog.probe(id, FullLogCounters.ENTER);
                        FullLog.probe(id, FullLogCounters.RETURN_OK);
                        if ((index & 1023) == 0) Thread.yield();
                    }
                } catch (Throwable error) { failure.compareAndSet(null, error); }
            }, "log-counter-" + thread);
            threads.add(producer);
            producer.start();
        }
        while (threads.stream().anyMatch(Thread::isAlive)) { FullLog.flushNow(); Thread.sleep(2); }
        for (Thread thread : threads) thread.join();
        check(failure.get() == null, "Concurrent producers complete: " + failure.get());
        FullLog.flushNow();
        FullLog.probe(disabled, FullLogCounters.EXPECTED);
        FullLog.setFeatureState(FEATURE, false);
        FullLog.setFeatureState(FEATURE, true);
        FullLog.probe(disabled, FullLogCounters.ENTER);
        FullLog.probe(disabled, FullLogCounters.RETURN_OK);
        FullLog.setFeatureState(FEATURE, false);
        FullLog.probeError(new IllegalArgumentException("disabled-numeric-error"), disabled);
        int late = FullLog.registerProbe("LateRegisteredFixture", "late()V", "");
        FullLog.probe(late, FullLogCounters.ENTER);
        FullLog.probe(late, FullLogCounters.RETURN_OK);
        FullLog.flushAt(System.nanoTime() + 2_000_000_000L);
        FullLog.stop();
        String text = readLogs(directory);
        long calls = 0, returns = 0;
        var matcher = java.util.regex.Pattern.compile("mixin=" + source + " calls=(\\d+) RETURN_OK=(\\d+)").matcher(text);
        while (matcher.find()) { calls += Long.parseLong(matcher.group(1)); returns += Long.parseLong(matcher.group(2)); }
        check(calls == (long) producers * count && returns == calls, "Exact concurrent counts: " + calls + "/" + returns);
        check(!text.contains("EXPECTED_CALLBACK_NOT_CALLED"), "Live snapshots/re-enable do not invent missing callbacks");
        check(text.contains("disabled-numeric-error") && text.contains("errors=1"), "Disabled feature errors survive");
        check(text.contains(" - LateRegisteredFixture\n"), "Late registration reaches footer");
        FullLog.probe(id, FullLogCounters.ENTER);
        FullLog.start(directory);
        FullLog.probe(id, FullLogCounters.ENTER);
        FullLog.probe(id, FullLogCounters.RETURN_OK);
        FullLog.stop();
        check(readLogs(directory).contains("mixin=" + source + " calls=1 RETURN_OK=1"), "Fresh counter session preserves IDs");
    }

    private static void pendingCallbacks() throws Exception {
        FullLog.setFeatureStates(Map.of(FEATURE, true));
        int id = FullLog.registerProbe("PendingFixture", "callback()V", FEATURE);
        int source = FullLogCounters.sourceId(id);
        int ended = FullLog.registerProbe("EndedThreadFixture", "callback()V", FEATURE);
        int endedSource = FullLogCounters.sourceId(ended);
        FullLogCounters.start();
        try {
            long now = System.nanoTime();
            FullLog.probe(id, FullLogCounters.EXPECTED);
            check(!missing(FullLogCounters.snapshot(now), source), "Allow callback time to enter");
            FullLog.probe(id, FullLogCounters.ENTER);
            FullLog.probe(id, FullLogCounters.RETURN_OK);
            FullLog.probe(id, FullLogCounters.EXPECTED);
            check(!missing(FullLogCounters.snapshot(now + 1_100_000_000L), source), "New call cannot inherit previous watchdog timeout");
            FullLog.probe(id, FullLogCounters.ENTER);
            FullLog.probe(id, FullLogCounters.RETURN_OK);
            FullLog.probe(id, FullLogCounters.EXPECTED);
            FullLogCounters.snapshot(now + 1_200_000_000L);
            for (int index = 0; index < 1000; index++) {
                FullLog.probe(id, FullLogCounters.EXPECTED);
                FullLog.probe(id, FullLogCounters.ENTER);
                FullLog.probe(id, FullLogCounters.RETURN_OK);
            }
            check(missing(FullLogCounters.snapshot(now + 2_300_000_000L), source), "Later successes cannot hide missing callback");
            FullLog.probe(id, FullLogCounters.ENTER);
            FullLog.probe(id, FullLogCounters.RETURN_OK);
            check(!missing(FullLogCounters.snapshot(now + 2_400_000_000L), source), "Delayed entry clears watchdog");
            Thread producer = new Thread(() -> FullLog.probe(ended, FullLogCounters.EXPECTED), "ended-pending-producer");
            producer.start();
            producer.join();
            FullLogCounters.snapshot(now + 3_000_000_000L);
            check(missing(FullLogCounters.snapshot(now + 4_100_000_000L), endedSource), "Thread retirement preserves missing callback");
            FullLog.setFeatureState(FEATURE, false);
            FullLog.setFeatureState(FEATURE, true);
            check(!missing(FullLogCounters.snapshot(now + 6_000_000_000L), endedSource), "New feature activation clears old watchdog");
        } finally { FullLogCounters.stop(); }
    }

    private static boolean missing(List<FullLogCounters.Report> reports, int source) {
        return reports.stream().anyMatch(report -> report.detail().contains("mixin=" + source + " ") && report.detail().contains("EXPECTED_CALLBACK_NOT_CALLED"));
    }

    private static void dictionaries(Path directory) throws Exception {
        String legend = "\n[MIXIN_IDS] BEGIN\n1 - vorga.phazeclient.mixins.HitColorFixtureMixin\n[MIXIN_IDS] END\n";
        FullLogWriter writer = new FullLogWriter(directory, 512, 2048, 100, () -> legend);
        for (int index = 0; index < 40; index++) writer.append("mixin=1 dictionary-record=" + index + "\n", false);
        writer.close();
        try (var files = Files.list(directory)) {
            List<Path> parts = files.sorted().toList();
            check(parts.size() > 1, "Dictionary fixture rotates");
            for (Path part : parts) {
                check(Files.readString(part).endsWith(legend), "Every part ends with dictionary");
                check(Files.size(part) <= 512, "Rotation reserves dictionary space");
            }
        }
        String text = readLogs(directory);
        for (int index = 0; index < 40; index++) check(text.contains("dictionary-record=" + index + "\n"), "Dictionary does not lose record " + index);
    }

    private static String readLogs(Path directory) throws Exception {
        StringBuilder text = new StringBuilder();
        try (var paths = Files.list(directory)) { for (Path file : paths.sorted().toList()) text.append(Files.readString(file)); }
        return text.toString();
    }

    private static void dictionaryGrowth(Path directory) throws Exception {
        String initial = "\n[MIXIN_IDS] BEGIN\n1 - InitialMixin\n[MIXIN_IDS] END\n";
        String expanded = initial.replace("[MIXIN_IDS] END", "2 - " + "LateRegisteredMixin".repeat(8) + "\n[MIXIN_IDS] END");
        var checkpoint = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var reads = new java.util.concurrent.atomic.AtomicInteger();
        FullLogWriter writer = new FullLogWriter(directory, 512, 16, 16, () -> {
            if (reads.incrementAndGet() == 1) return initial;
            checkpoint.countDown();
            try {
                if (!release.await(5, TimeUnit.SECONDS)) throw new AssertionError("Dictionary growth fixture was not released");
            } catch (InterruptedException error) { throw new AssertionError(error); }
            return expanded;
        });
        try {
            writer.append("near-limit-record=" + "x".repeat(350) + "\n", true);
            check(checkpoint.await(2, TimeUnit.SECONDS), "Writer reaches dictionary checkpoint after near-limit record");
        } finally { release.countDown(); writer.close(); }
        int parts = 0;
        try (var files = Files.list(directory)) {
            for (Path file : files.toList()) {
                parts++;
                check(Files.size(file) <= 512, "Late dictionary growth respects the part limit: " + Files.size(file));
                check(Files.readString(file).endsWith("[MIXIN_IDS] END\n"), "Late registration preserves each part footer");
            }
        }
        String text = readLogs(directory);
        check(parts == 2 && text.contains("near-limit-record=") && text.contains("2 - LateRegisteredMixin"), "Growing dictionary rotates without losing records or IDs");
    }

    private static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); }

    public static class ProbeFixture {
        public static int number(int value) { return value < 0 ? -value : value; }
        public static int invokeNumber(int value) { return number(value); }
        public static long wide() { return 42L; }
        public static double decimal() { return 1.25; }
        public static Object object() { return "okay"; }
        public static long feature(long value) { return 3L + vorga.phazeclient.implement.features.modules.other.FullLogProbeFeature.add(value, 2L); }
        public static String untouched() { return "untouched"; }
        public static String caught() {
            try { throw new IllegalArgumentException("fixture-caught"); }
            catch (IllegalArgumentException error) { return "caught"; }
        }
        public static void thrown() { throw new IllegalStateException("fixture-thrown"); }
    }

    private static final class IOExceptionFixture extends Exception {
        private IOExceptionFixture(String text) { super(text); }
    }
}
