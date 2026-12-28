package vorga.phazeclient.core;

import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.ModuleProvider;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

public final class ClientModulePolicyChecks {
    private static final class Probe extends Module {
        final List<String> events = new ArrayList<>();
        boolean allowed = true;

        Probe(boolean toggle) { super("module.probe.name", ModuleCategory.OTHER, toggle); }
        @Override public boolean isServerAllowed() { return allowed; }
        @Override public void activate() { events.add("on"); }
        @Override public void deactivate() { events.add("off"); }

        void expect(String... expected) {
            if (!events.equals(List.of(expected))) throw new AssertionError("Unexpected callbacks " + events);
            events.clear();
        }
    }

    private static final class Policy implements Module.Policy {
        boolean locked;
        boolean inWorld = true;
        final Probe probe;

        Policy(Probe probe) {
            this.probe = probe;
            var registry = new ModuleProvider();
            registry.register(probe);
            registry.seal(this);
        }

        @Override public boolean isServerLocked(Module module) { return locked; }
        @Override public boolean inWorld() { return inWorld; }
        @Override public void requestFeatureStatus(String id) { probe.events.add("request " + id); }
        @Override public void moduleChanged(Module module) {
            if (module != probe) throw new AssertionError("Wrong module");
            probe.events.add("log");
        }
    }

    public static void main(String[] args) {
        priority();
        var probe = new Probe(true);
        var policy = new Policy(probe);
        Module.setGlobalStateChangeListener(module -> probe.events.add("save"));
        try {
            transitions(probe, policy);
            batches(probe, policy);
            var always = new Probe(false);
            var rules = new Policy(always);
            rules.locked = true;
            always.syncServerLock();
            if (always.isVisible() || always.isEnabled()) throw new AssertionError("Always-on lock ignored");
            rules.locked = false;
            always.syncServerLock();
            if (!always.isEnabled()) throw new AssertionError("Always-on module stayed disabled");
            always.expect();
            probe.expect();
        } finally {
            Module.setGlobalStateChangeListener(null);
        }
    }

    private static void transitions(Probe probe, Policy policy) {
        policy.locked = true;
        probe.setState(true);
        probe.setStateSilent(true);
        if (probe.isState() || probe.isVisible()) throw new AssertionError("Blocked enable");
        probe.restoreStateSilent(true);
        if (!probe.isState() || probe.isEnabled()) throw new AssertionError("Lost requested state");
        probe.syncServerLock();
        probe.expect();
        policy.locked = false;
        probe.syncServerLock();
        probe.syncServerLock();
        probe.expect("on");
        policy.locked = true;
        probe.syncServerLock();
        probe.syncServerLock();
        if (!probe.isState() || probe.isEnabled()) throw new AssertionError("Suppression changed preference");
        probe.setState(false);
        probe.expect("off", "log", "save");
        policy.locked = false;
        probe.setState(true);
        probe.syncServerLock();
        probe.expect("request probe", "on", "log", "save");
        probe.setStateSilent(false);
        probe.setStateSilent(false);
        probe.expect("log");
        policy.locked = true;
        probe.syncServerLock();
        policy.locked = false;
        probe.restoreStateSilent(true);
        probe.syncServerLock();
        probe.setStateSilent(false);
        probe.expect("log", "log");
        policy.inWorld = false;
        probe.restoreState(true);
        probe.switchState();
        probe.expect("request probe", "log", "save", "log", "save");
        policy.inWorld = true;
    }

    private static void batches(Probe probe, Policy policy) {
        probe.batchStateChanges(() -> {
            probe.setKey(41);
            probe.batchStateChanges(() -> probe.setState(true));
        });
        probe.expect("request probe", "on", "log", "save");
        probe.batchStateChanges(() -> { probe.setKey(42); probe.setKey(41); });
        probe.expect();
        probe.setState(false);
        probe.expect("off", "log", "save");
        policy.locked = true;
        probe.batchStateChanges(() -> probe.restoreState(true));
        probe.expect("log", "save");
        if (!probe.isState() || probe.isEnabled()) throw new AssertionError("Locked paste activated module");
    }

    private static void priority() {
        var module = new Probe(true);
        var calls = new AtomicInteger();
        var rules = new HashSet<String>();
        var policy = new ClientModulePolicy(id -> {
            if (!id.equals("probe")) throw new AssertionError(id);
            calls.incrementAndGet();
            return rules.contains("offline");
        }, () -> rules.contains("connected") ? "host" : null,
                id -> rules.contains("allow"), id -> !rules.contains("mirror"),
                id -> rules.contains("block"), id -> rules.contains("feature"));
        var registry = new ModuleProvider();
        registry.register(module);
        registry.seal(policy);
        module.allowed = false;
        if (!module.isVisible() || calls.get() != 1) throw new AssertionError("Offline lookup repeated");
        rules.add("connected");
        if (!module.isServerLocked()) throw new AssertionError("Module restriction ignored");
        module.allowed = true;
        if (module.isServerLocked()) throw new AssertionError("Unexpected default restriction");
        for (String rule : List.of("mirror", "block", "feature")) {
            rules.add(rule);
            if (!module.isServerLocked()) throw new AssertionError(rule);
            rules.remove(rule);
        }
        module.allowed = false;
        rules.addAll(List.of("allow", "mirror", "block", "feature"));
        if (module.isServerLocked()) throw new AssertionError("Explicit allowance lost priority");
        rules.add("offline");
        if (module.isVisible()) throw new AssertionError("Offline fallback lost priority");
    }
}
