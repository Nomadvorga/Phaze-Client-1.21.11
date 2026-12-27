package vorga.phazeclient.implement.menu.components.implement.other;

import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.base.util.MessengerPrefs;
import vorga.phazeclient.base.util.MessengerService;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** One row owns its label, availability, read and write operations. Language is resolved at draw time. */
final class MessengerSettingRow {
    private final String label, description, hoverKey, switchKey;
    private final Predicate<MessengerPrefs> enabled, value;
    private final Consumer<MessengerPrefs> toggle;

    private MessengerSettingRow(String key, Predicate<MessengerPrefs> enabled,
                              Predicate<MessengerPrefs> value, Consumer<MessengerPrefs> toggle) {
        this.label = key;
        this.description = key + "_desc";
        this.hoverKey = "setting:" + key;
        this.switchKey = "setting-state:" + key;
        this.enabled = enabled;
        this.value = value;
        this.toggle = toggle;
    }

    static List<MessengerSettingRow> rows(MessengerService service, MessengerActions.Channel feedback, Runnable error) {
        return List.of(
                new MessengerSettingRow("messenger.set_share", prefs -> true, prefs -> service.isSharingServer(),
                        prefs -> service.setShareServer(!service.isSharingServer(), feedback.begin((success, status) -> {
                            if (!success) error.run();
                        }))),
                new MessengerSettingRow("messenger.set_toasts", prefs -> true, MessengerPrefs::toasts,
                        prefs -> prefs.setToasts(!prefs.toasts())),
                new MessengerSettingRow("messenger.set_online", MessengerPrefs::toasts, MessengerPrefs::friendOnlineToasts,
                        prefs -> prefs.setFriendOnlineToasts(!prefs.friendOnlineToasts())),
                new MessengerSettingRow("messenger.set_dnd", prefs -> true, MessengerPrefs::doNotDisturb,
                        prefs -> prefs.setDoNotDisturb(!prefs.doNotDisturb())),
                new MessengerSettingRow("messenger.set_team", prefs -> true, MessengerPrefs::highlightTeammates,
                        prefs -> prefs.setHighlightTeammates(!prefs.highlightTeammates())));
    }

    String label() { return Lang.t(label); }
    String description() { return Lang.t(description); }
    String hoverKey() { return hoverKey; }
    String switchKey() { return switchKey; }
    boolean enabled(MessengerPrefs prefs) { return enabled.test(prefs); }
    boolean value(MessengerPrefs prefs) { return value.test(prefs); }

    void toggle(MessengerPrefs prefs) {
        if (enabled(prefs)) toggle.accept(prefs);
    }
}
