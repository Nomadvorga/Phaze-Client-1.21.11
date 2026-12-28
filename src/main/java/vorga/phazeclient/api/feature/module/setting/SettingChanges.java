package vorga.phazeclient.api.feature.module.setting;

import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/** Synchronous snapshots. A handle owns one registration, even for duplicate callbacks. */
final class SettingChanges<T> {
    private final CopyOnWriteArrayList<Registration> registrations = new CopyOnWriteArrayList<>();

    Runnable subscribe(Consumer<T> listener) {
        Registration registration = new Registration(Objects.requireNonNull(listener));
        registrations.add(registration);
        return registration;
    }

    void publish(T source) {
        if (registrations.isEmpty()) return;
        for (Registration registration : registrations) {
            Consumer<T> listener = registration.listener;
            if (listener == null) continue;
            try {
                listener.accept(source);
            } catch (RuntimeException failure) {
                // An optional observer must not prevent the module's own change callback.
                System.getLogger(SettingChanges.class.getName()).log(System.Logger.Level.WARNING,
                        "Setting observer failed for " + source.getClass().getName(), failure);
            }
        }
    }

    private final class Registration implements Runnable {
        private volatile Consumer<T> listener;

        private Registration(Consumer<T> listener) {
            this.listener = listener;
        }

        @Override
        public void run() {
            listener = null;
            registrations.remove(this);
        }
    }
}
