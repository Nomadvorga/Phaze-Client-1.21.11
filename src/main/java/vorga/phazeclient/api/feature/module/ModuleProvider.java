package vorga.phazeclient.api.feature.module;

import org.slf4j.LoggerFactory;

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
    private Module.Policy policy;
    private final List<Module> modules = new ArrayList<>();
    private final List<Module> view = Collections.unmodifiableList(modules);
    private final List<Reset> scoped = new ArrayList<>();
    private final List<Reset> heldInputs = new ArrayList<>();
    private final Set<Class<?>> registeredClasses = new HashSet<>();
    private final Map<Class<?>, Module> byType = new HashMap<>();
    private final Map<String, Module> byId = new HashMap<>();

    public void register(Module module) {
        Objects.requireNonNull(module, "module");
        String identifier = module.getIdentifier();
        if (identifier == null || identifier.isBlank() || !identifier.equals(identifier.strip())) {
            throw new IllegalArgumentException("Invalid module ID: " + identifier);
        }
        String id = identifier.toLowerCase(Locale.ROOT);
        if (byId.get(id) == module) return;
        if (policy != null) throw new IllegalStateException("Module registration is closed");
        if (byId.containsKey(id)) throw new IllegalArgumentException("Duplicate module ID: " + id);
        if (!registeredClasses.add(module.getClass())) {
            throw new IllegalArgumentException("Duplicate module class: " + module.getClass().getName());
        }
        modules.add(module);
        if (module instanceof ConnectionScoped state) {
            Reset reset = new Reset(state);
            scoped.add(reset);
            if (state instanceof ConnectionScoped.Input) heldInputs.add(reset);
        }
        byId.put(id, module);
        // Preserve the first assignable match for base-class lookups.
        for (Class<?> type = module.getClass(); Module.class.isAssignableFrom(type); type = type.getSuperclass()) {
            byType.putIfAbsent(type, module);
        }
    }

    /** Close registration before publishing the provider or applying a profile. */
    public void seal(Module.Policy policy) {
        Objects.requireNonNull(policy, "policy");
        if (this.policy == policy) return;
        if (this.policy != null) throw new IllegalStateException("Module registration is closed");
        for (Module module : modules) {
            if (module.hasPolicy()) throw new IllegalStateException("Module already bound: " + module.getIdentifier());
        }
        for (Module module : modules) module.bindPolicy(policy);
        this.policy = policy;
    }

    public void resetConnectionState() {
        for (Reset reset : scoped) reset.run();
    }

    public void releaseInputs() {
        for (int i = 0; i < heldInputs.size(); i++) heldInputs.get(i).run();
    }

    // A failed reset must not abort the Fabric listener or strand another module's held keys.
    // Loss of focus retries every tick. Report once per failure streak on the client thread.
    private static final class Reset {
        private final ConnectionScoped target;
        private boolean reported;

        Reset(ConnectionScoped target) {
            this.target = target;
        }

        void run() {
            try {
                target.resetConnectionState();
                reported = false;
            } catch (VirtualMachineError | ThreadDeath fatal) {
                throw fatal;
            } catch (RuntimeException | Error failure) {
                if (!reported) {
                    reported = true;
                    LoggerFactory.getLogger(ModuleProvider.class).warn("Failed to reset {} ({})",
                            target.getClass().getName(), failure.getClass().getName());
                }
            }
        }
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
