package vorga.phazeclient.implement.config;

import org.slf4j.LoggerFactory;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.BooleanSupplier;

/** Delay irreversible effects until the final profile values have been applied successfully. */
public final class ConfigEffects {
    private static final ThreadLocal<Set<Runnable>> PENDING = new ThreadLocal<>();

    private ConfigEffects() {}

    public static void afterApply(Runnable action) {
        Set<Runnable> pending = PENDING.get();
        if (pending == null) action.run();
        else pending.add(action);
    }

    /** Defer external effects across all modules until the caller has also committed its disk selection. */
    public static boolean applyAndCommit(Runnable changes, Runnable rollback, BooleanSupplier commit) {
        Set<Runnable> parent = PENDING.get();
        Set<Runnable> local = new LinkedHashSet<>();
        PENDING.set(local);
        try {
            boolean committed;
            try {
                changes.run();
                committed = commit.getAsBoolean();
            } catch (RuntimeException failure) {
                try {
                    rollback.run();
                } catch (RuntimeException undo) {
                    failure.addSuppressed(undo);
                }
                throw failure;
            }
            if (!committed) {
                rollback.run();
                return false;
            }
        } finally {
            if (parent == null) PENDING.remove();
            else PENDING.set(parent);
        }
        if (parent == null) flush(local);
        else parent.addAll(local);
        return true;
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
        flush(pending);
    }

    private static void flush(Set<Runnable> pending) {
        for (Runnable action : pending) {
            try {
                action.run();
            } catch (RuntimeException failure) {
                LoggerFactory.getLogger(ConfigEffects.class).error("Post-load update failed", failure);
            }
        }
    }
}
