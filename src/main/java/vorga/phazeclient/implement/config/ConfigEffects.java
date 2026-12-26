package vorga.phazeclient.implement.config;

import org.slf4j.LoggerFactory;

import java.util.LinkedHashSet;
import java.util.Set;

/** Delay irreversible effects until the final profile values have been applied successfully. */
public final class ConfigEffects {
    private static final ThreadLocal<Set<Runnable>> PENDING = new ThreadLocal<>();

    private ConfigEffects() {}

    public static void afterApply(Runnable action) {
        Set<Runnable> pending = PENDING.get();
        if (pending == null) action.run();
        else pending.add(action);
    }

    static void apply(Runnable changes) {
        if (PENDING.get() != null) {
            changes.run();
            return;
        }
        Set<Runnable> pending = new LinkedHashSet<>();
        PENDING.set(pending);
        try {
            changes.run();
        } finally {
            PENDING.remove();
        }
        // An exception above also discards effects from the rollback. A completed effect cannot be undone.
        for (Runnable action : pending) {
            try {
                action.run();
            } catch (RuntimeException failure) {
                LoggerFactory.getLogger(ConfigEffects.class).error("Post-load update failed", failure);
            }
        }
    }
}
