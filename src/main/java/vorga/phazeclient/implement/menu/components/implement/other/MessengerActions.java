package vorga.phazeclient.implement.menu.components.implement.other;

import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Actions belong to the UI that initiated them. Workers only publish to their own attempt. */
final class MessengerActions {
    private static final long CONFIRM_WINDOW_MS = 3_000L;
    private final Supplier<String> status;
    private String armedAction;
    private String armedGroup;
    private String armedProfile;
    private long armedAt;
    final Channel form = new Channel();
    final Channel nick = new Channel();
    final Channel navigation = new Channel();
    final Channel profile = new Channel();
    final Channel point = new Channel();
    final Channel group = new Channel();
    final Channel feedback = new Channel();

    MessengerActions(Supplier<String> status) {
        this.status = status;
    }

    boolean armed(String action, String group, String profile, long now) {
        return action.equals(armedAction) && Objects.equals(group, armedGroup) && Objects.equals(profile, armedProfile)
                && now >= armedAt && now - armedAt < CONFIRM_WINDOW_MS;
    }

    boolean confirm(String action, String group, String profile, long now) {
        if (armed(action, group, profile, now)) {
            disarm();
            return true;
        }
        armedAction = action;
        armedGroup = group;
        armedProfile = profile;
        armedAt = now;
        return false;
    }

    void disarm() {
        armedAction = null;
        armedGroup = null;
        armedProfile = null;
    }

    private static final class Attempt {
        volatile Runnable completed;
    }

    final class Channel {
        private Attempt current;

        boolean pending() { return current != null; }
        void detach() { current = null; }

        <T> Consumer<T> begin(BiConsumer<T, String> apply) {
            Attempt attempt = new Attempt();
            current = attempt;
            return result -> {
                String message = status.get();
                attempt.completed = () -> apply.accept(result, message);
            };
        }

        private void drain() {
            if (current == null) return;
            Runnable completion = current.completed;
            if (completion == null) return;
            current = null;
            completion.run();
        }
    }

    /** Call once on the client thread before drawing the next frame. */
    void drain() {
        navigation.drain();
        group.drain();
        form.drain();
        nick.drain();
        profile.drain();
        point.drain();
        feedback.drain();
    }

    void detachAll() {
        disarm();
        navigation.detach();
        group.detach();
        form.detach();
        nick.detach();
        profile.detach();
        point.detach();
        feedback.detach();
    }

    /** Rejection during shutdown can finish on a different thread from a normal response. */
    BiConsumer<String, Boolean> inviteBatch(Set<String> targets, BiConsumer<Set<String>, String> apply) {
        Attempt attempt = new Attempt();
        form.current = attempt;
        return new BiConsumer<>() {
            private final Set<String> waiting = new HashSet<>(targets);
            private final Set<String> failed = new HashSet<>();
            private String error;

            @Override
            public synchronized void accept(String id, Boolean success) {
                if (!waiting.remove(id)) return;
                if (!Boolean.TRUE.equals(success)) {
                    if (failed.isEmpty()) error = status.get();
                    failed.add(id);
                }
                if (waiting.isEmpty()) {
                    Set<String> retry = Set.copyOf(failed);
                    attempt.completed = () -> apply.accept(retry, error);
                }
            }
        };
    }
}
