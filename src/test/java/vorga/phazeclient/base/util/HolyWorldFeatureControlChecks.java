package vorga.phazeclient.base.util;

import com.google.gson.JsonParser;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Handle;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public final class HolyWorldFeatureControlChecks {
    private static final String SERVICE = "vorga/phazeclient/base/util/HolyWorldFeatureControlService";
    private static int checks;

    public static void main(String[] args) throws Exception {
        retryTiming();
        requestAndResponseContracts();
        lockEnforcementContracts();
        lifecycleContracts();
        retryWorkerShutdown();
        optionalPlayerEntries();
        System.out.println("HolyWorld feature-control checks passed: " + checks);
    }

    private static void retryTiming() {
        check(HolyWorldFeatureControlService.isRequestCooldownActive(50_000L, 45_001L),
                "requests inside the 10-second cooldown are rejected");
        check(!HolyWorldFeatureControlService.isRequestCooldownActive(55_000L, 45_000L),
                "a request is allowed exactly at the cooldown boundary");
        check(HolyWorldFeatureControlService.initialRetryDelayMs(50_000L, 45_000L) == 5_100L,
                "a fast reconnect preserves the remaining cooldown before retrying");
        check(HolyWorldFeatureControlService.initialRetryDelayMs(60_000L, 45_000L) == 10_000L,
                "ordinary retries wait at least ten seconds");
        for (int attempt = 0; attempt < 5; attempt++) {
            check(HolyWorldFeatureControlService.nextRetryDelayMs(attempt) == 10_000L,
                    "initial retry cadence is never faster than ten seconds");
        }
        check(HolyWorldFeatureControlService.nextRetryDelayMs(5) == 20_000L
                        && HolyWorldFeatureControlService.nextRetryDelayMs(6) == 40_000L
                        && HolyWorldFeatureControlService.nextRetryDelayMs(7) == 60_000L
                        && HolyWorldFeatureControlService.nextRetryDelayMs(20) == 60_000L,
                "retries back off and cap at one minute");
    }

    private static void requestAndResponseContracts() throws Exception {
        ClassNode service = readClass(SERVICE);
        MethodNode request = method(service, "requestServerRules");
        check(callIndex(request, SERVICE, "isRequestCooldownActive") >= 0,
                "every request path goes through the cooldown, with no force bypass");

        MethodNode retry = method(service, "retry");
        check(callIndex(retry, SERVICE, "scheduleRetry") >= 0
                        && service.methods.stream().anyMatch(callback -> callback.name.startsWith("lambda$scheduleRetry$")
                        && callIndex(callback, "net/minecraft/client/MinecraftClient", "execute") >= 0)
                        && service.methods.stream().anyMatch(callback -> callback.name.startsWith("lambda$scheduleRetry$")
                        && callIndex(callback, SERVICE, "retry") >= 0),
                "retries remain scheduled and client-thread work is dispatched");

        MethodNode handler = method(service, "handlePayload");
        check(hasStringConstant(handler, "event") && hasStringConstant(handler, "payload")
                        && callIndex(handler, SERVICE, "parseBlocklist") >= 0
                        && callIndex(handler, SERVICE, "enforceServerLocks") >= 0,
                "push event payload updates replace the blocklist and enforce locks immediately");
        check(callIndex(handler, SERVICE, "getString") >= 0,
                "RPC responses validate their request identifier before applying a result");

        List<MethodNode> joinCallbacks = service.methods.stream()
                .filter(candidate -> candidate.name.startsWith("lambda$onJoin$"))
                .toList();
        ClassNode events = readClass("vorga/phazeclient/core/ClientEvents");
        check(callIndex(method(events, "join"), SERVICE, "onJoin") >= 0
                        && callIndex(method(events, "disconnect"), SERVICE, "resetCache") >= 0
                        && callIndex(method(service, "onJoin"), SERVICE, "resetCache") >= 0
                        && joinCallbacks.stream().anyMatch(candidate -> callIndex(candidate, SERVICE, "requestServerRules") >= 0
                        && callIndex(candidate, SERVICE, "startRetryTask") >= 0),
                "each server join clears stale state, requests status and starts retrying");
    }

    private static void lockEnforcementContracts() throws Exception {
        ClassNode module = readClass("vorga/phazeclient/api/feature/module/Module");
        for (String name : List.of("setState", "setStateSilent")) {
            check(callIndex(method(module, name), module.name, "isServerLocked") >= 0,
                    name + " rejects enables while the module is server-blocked");
        }
        check(callIndex(method(module, "isEnabled"), module.name, "isServerLocked") >= 0,
                "always-on modules also report disabled while blocked");

        ClassNode service = readClass(SERVICE);
        MethodNode enforce = method(service, "enforceServerLocks");
        check(callIndex(enforce, "vorga/phazeclient/api/feature/module/Module", "syncServerLock") >= 0
                        && callIndex(enforce, "vorga/phazeclient/implement/menu/MenuScreen", "closeModuleDetail") >= 0,
                "central enforcement synchronizes modules and closes a newly blocked detail view");

        ClassNode playerMixin = readClass("vorga/phazeclient/mixins/ClientPlayerEntityMixin");
        MethodNode host = method(playerMixin, "phaze$detectHostChange");
        int observe = callIndex(host, "vorga/phazeclient/base/util/RemoteRulesService", "observeHost");
        check(callIndex(method(playerMixin, "onTick"), playerMixin.name, host.name) >= 0
                        && observe >= 0 && callIndex(host, SERVICE, "onHostChange") > observe,
                "the active rules service observes host changes before feature control refreshes");
        check(callIndex(method(playerMixin, "onTick"), playerMixin.name, "phaze$enforceServerLocks") >= 0,
                "server locks are centrally enforced each client tick");
    }

    // features::stop must be registered with the owner before init can fail.
    private static boolean invokesIsolatedStop(MethodNode callback) {
        for (AbstractInsnNode instruction : callback.instructions) {
            if (!(instruction instanceof InvokeDynamicInsnNode reference)
                    || !reference.bsm.getOwner().equals("java/lang/invoke/LambdaMetafactory")
                    || !(reference.getNext() instanceof MethodInsnNode run)
                    || !run.owner.equals("vorga/phazeclient/core/ClientLifetime") || !run.name.equals("onClose")) continue;
            for (Object argument : reference.bsmArgs) {
                if (argument instanceof Handle target && target.getOwner().equals(SERVICE)
                        && target.getName().equals("stop") && target.getDesc().equals("()V")) return true;
            }
        }
        return false;
    }

    private static void lifecycleContracts() throws Exception {
        ClassNode features = readClass(SERVICE);
        MethodNode close = method(features, "stop");
        MethodNode startup = method(readClass("vorga/phazeclient/core/ClientServices"), "start");
        check(invokesIsolatedStop(startup)
                        && callIndex(startup, "vorga/phazeclient/core/ClientLifetime", "onClose") < callIndex(startup, SERVICE, "init")
                        && callIndex(close, SERVICE, "resetCache") >= 0
                        && callIndex(method(features, "resetCache"), SERVICE, "stopRetryTask") >= 0
                        && callIndex(close, "net/fabricmc/fabric/api/client/networking/v1/ClientPlayNetworking", "unregisterGlobalReceiver") >= 0
                        && callIndex(close, "java/util/concurrent/ScheduledExecutorService", "shutdownNow") >= 0,
                "client shutdown cancels feature retries and closes the scheduler");

        ClassNode rules = readClass("vorga/phazeclient/base/util/RemoteRulesService");
        ClassNode events = readClass("vorga/phazeclient/base/util/PhazeEventService");
        check(callIndex(method(rules, "stop"), events.name, "stop") >= 0
                        && callIndex(method(rules, "stop"), "java/util/concurrent/ScheduledExecutorService", "shutdownNow") >= 0,
                "stopping rules also stops the event stream and polling");
        check(callIndex(method(events, "runForever"), "java/util/concurrent/ExecutorService", "isShutdown") >= 0
                        && callIndex(method(events, "stop"), "java/util/concurrent/ExecutorService", "shutdownNow") >= 0,
                "a stopped event worker does not keep reconnecting");
        PhazeEventService service = PhazeEventService.getInstance();
        service.stop();
        service.stop();
        service.start();
        check(!service.isConnected(), "late starts and repeated stops are harmless after client shutdown");
    }

    private static void retryWorkerShutdown() throws Exception {
        var features = HolyWorldFeatureControlService.getInstance();
        var field = HolyWorldFeatureControlService.class.getDeclaredField("scheduler");
        field.setAccessible(true);
        var scheduler = (ScheduledExecutorService) field.get(features);
        var started = new CountDownLatch(1);
        var interrupted = new CountDownLatch(1);
        scheduler.execute(() -> {
            started.countDown();
            try {
                new CountDownLatch(1).await();
            } catch (InterruptedException expected) {
                interrupted.countDown();
            }
        });
        try {
            check(started.await(5, TimeUnit.SECONDS), "feature retry worker started");
        } finally {
            features.stop();
        }
        features.stop();
        features.init();
        check(scheduler.isTerminated() && interrupted.getCount() == 0,
                "feature retry worker finishes before stop returns and never restarts");
    }

    private static void optionalPlayerEntries() {
        Set<String> players = new HashSet<>();
        PhazePlayerPresence.collectArray(JsonParser.parseString("""
                ["First", {"username":null}, {"name":{}}, {"username":["Invalid"]}, null,
                 {"username":"Second"}, {"name":"Third"}, "FIRST", "  "]
                """), players);
        check(players.equals(Set.of("first", "second", "third")),
                "incomplete player entries do not prevent reading the rest of a rules update");
    }

    private static boolean hasStringConstant(MethodNode method, String expected) {
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof LdcInsnNode ldc && expected.equals(ldc.cst)) return true;
        }
        return false;
    }

    private static ClassNode readClass(String name) throws Exception {
        try (InputStream stream = HolyWorldFeatureControlChecks.class.getClassLoader()
                .getResourceAsStream(name + ".class")) {
            if (stream == null) throw new AssertionError("Missing class: " + name);
            ClassNode node = new ClassNode();
            new ClassReader(stream).accept(node, ClassReader.SKIP_FRAMES);
            return node;
        }
    }

    private static MethodNode method(ClassNode type, String name) {
        return type.methods.stream().filter(candidate -> candidate.name.equals(name)).findFirst().orElseThrow();
    }

    private static List<MethodInsnNode> calls(MethodNode method) {
        List<MethodInsnNode> result = new ArrayList<>();
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode call) result.add(call);
        }
        return result;
    }

    private static int callIndex(MethodNode method, String owner, String name) {
        List<MethodInsnNode> calls = calls(method);
        for (int i = 0; i < calls.size(); i++) {
            if (calls.get(i).owner.equals(owner) && calls.get(i).name.equals(name)) return i;
        }
        return -1;
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
}
