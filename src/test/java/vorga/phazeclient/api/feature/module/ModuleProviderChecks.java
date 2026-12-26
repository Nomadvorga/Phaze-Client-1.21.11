package vorga.phazeclient.api.feature.module;

import java.util.List;

public final class ModuleProviderChecks {
    private static class First extends Module {
        First(String name) { super(name, ModuleCategory.OTHER); }
    }
    private static final class Second extends Module {
        Second(String name) { super(name, ModuleCategory.OTHER); }
    }

    public static void main(String[] args) {
        ModuleProvider registry = new ModuleProvider();
        var first = new First("module.one.name");
        var second = new Second("two");
        registry.register(first);
        registry.register(first);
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
