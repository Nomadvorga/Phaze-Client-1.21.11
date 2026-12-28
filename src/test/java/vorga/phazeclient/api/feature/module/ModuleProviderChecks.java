package vorga.phazeclient.api.feature.module;

import java.util.List;
import java.util.Locale;

public final class ModuleProviderChecks {
    private static class First extends Module {
        First(String name) { super(name, ModuleCategory.OTHER); }
    }
    private static final class Second extends Module {
        Second(String name) { super(name, ModuleCategory.OTHER); }
    }

    public static void main(String[] args) {
        Locale original = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            if (!ModuleCategory.UTILITIES.getIdentifier().equals("utilities")) {
                throw new AssertionError("Category ID depends on the host language");
            }
        } finally {
            Locale.setDefault(original);
        }
        class Probe extends Module {
            int lookups;
            Probe(boolean toggle) { super("probe", ModuleCategory.OTHER, toggle, true); }
            @Override public boolean isServerLocked() { lookups++; return true; }
        }
        var toggle = new Probe(true);
        if (toggle.isEnabled() || toggle.lookups != 0) throw new AssertionError("Disabled module queried server rules");
        toggle.state = true;
        if (toggle.isEnabled() || toggle.lookups != 1) throw new AssertionError("Active module skipped server rules");
        var alwaysOn = new Probe(false);
        if (alwaysOn.isEnabled() || alwaysOn.lookups != 1 || !alwaysOn.isCanBind()) {
            throw new AssertionError("Always-on module must retain binding and obey server rules");
        }
        ModuleProvider registry = new ModuleProvider();
        var first = new First("module.one.name");
        var second = new Second("two");
        registry.register(first);
        registry.register(first);
        reject(registry, new Second(null));
        reject(registry, new Second("module.name"));
        reject(registry, new Second("module..name"));
        reject(registry, new Second("  "));
        reject(registry, new Second(" two"));
        reject(registry, new Second("two "));
        reject(registry, new Second("ONE"));
        reject(registry, new First("two"));
        registry.register(second);
        if (!registry.getModules().equals(List.of(first, second)) || registry.get("ONE") != first
                || registry.get(Module.class) != first || registry.get(Second.class) != second
                || registry.get("missing") != null) throw new AssertionError("Registry order or index mismatch");
        try {
            registry.getModules().clear();
            throw new AssertionError("Direct mutation bypasses registry indexes");
        } catch (UnsupportedOperationException expected) {
            if (registry.getModules().size() != 2) throw new AssertionError();
        }
        sealing(registry, first);
    }

    private static void sealing(ModuleProvider registry, First first) {
        var policy = new Module.Policy() {
            @Override public boolean isServerLocked(Module module) { return module == first; }
            @Override public boolean inWorld() { return false; }
            @Override public void requestFeatureStatus(String id) { throw new AssertionError(id); }
            @Override public void moduleChanged(Module module) { throw new AssertionError(module); }
        };
        registry.seal(policy);
        registry.seal(policy);
        registry.register(first);
        Module late = new Module("late", ModuleCategory.OTHER);
        try {
            registry.register(late);
            throw new AssertionError("Late module accepted");
        } catch (IllegalStateException expected) {
            if (registry.get("late") != null || registry.getModules().size() != 2) throw new AssertionError();
        }
        var conflicting = new ModuleProvider();
        conflicting.register(late);
        conflicting.register(first);
        try {
            conflicting.seal(policy);
            throw new AssertionError("Shared module rebound");
        } catch (IllegalStateException expected) {
            if (late.hasPolicy() || !first.isServerLocked()) throw new AssertionError("Partial binding");
        }
    }

    private static void reject(ModuleProvider registry, Module duplicate) {
        try {
            registry.register(duplicate);
            throw new AssertionError("Duplicate accepted");
        } catch (IllegalArgumentException expected) {
            if (registry.getModules().size() != 1) throw new AssertionError();
        }
    }
}
