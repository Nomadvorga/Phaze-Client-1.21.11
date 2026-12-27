package vorga.phazeclient.api.feature.module;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Populated during client initialization. Consumers share an ordered read-only view. */
public final class ModuleProvider {
    private final List<Module> modules = new ArrayList<>();
    private final List<Module> view = Collections.unmodifiableList(modules);
    private final List<ConnectionScoped> scoped = new ArrayList<>();
    private final List<ConnectionScoped.Input> heldInputs = new ArrayList<>();
    private final Set<Class<?>> registeredClasses = new HashSet<>();
    private final Map<Class<?>, Module> byType = new HashMap<>();
    private final Map<String, Module> byId = new HashMap<>();

    public void register(Module module) {
        Objects.requireNonNull(module, "module");
        String id = module.getIdentifier().toLowerCase(Locale.ROOT);
        if (byId.get(id) == module) return;
        if (id.isBlank() || byId.containsKey(id)) throw new IllegalArgumentException("Invalid or duplicate module ID: " + id);
        if (!registeredClasses.add(module.getClass())) {
            throw new IllegalArgumentException("Duplicate module class: " + module.getClass().getName());
        }
        modules.add(module);
        if (module instanceof ConnectionScoped state) scoped.add(state);
        if (module instanceof ConnectionScoped.Input input) heldInputs.add(input);
        byId.put(id, module);
        // Preserve the first assignable match for base-class lookups.
        for (Class<?> type = module.getClass(); Module.class.isAssignableFrom(type); type = type.getSuperclass()) {
            byType.putIfAbsent(type, module);
        }
    }

    public void resetConnectionState() {
        for (ConnectionScoped state : scoped) state.resetConnectionState();
    }

    public void releaseInputs() {
        for (int i = 0; i < heldInputs.size(); i++) heldInputs.get(i).resetConnectionState();
    }

    public List<Module> getModules() {
        return view;
    }

    @SuppressWarnings("unchecked")
    public <T extends Module> T get(String name) {
        return name == null ? null : (T) byId.get(name.toLowerCase(Locale.ROOT));
    }

    public <T extends Module> T get(Class<T> type) {
        return type.cast(byType.get(type));
    }
}
