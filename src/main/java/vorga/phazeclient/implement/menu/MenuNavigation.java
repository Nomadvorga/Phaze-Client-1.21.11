package vorga.phazeclient.implement.menu;

import vorga.phazeclient.implement.menu.MenuScreen.TopTab;

import java.util.Objects;
import java.util.function.BooleanSupplier;

/** Derive the selected tab from live views, including changes made outside the tab bar. */
record MenuNavigation(Panel configs, Panel cosmetics, Panel chat, Details details, Runnable showAllModules) {
    record Panel(BooleanSupplier active, Runnable open, Runnable close) {}

    record Details(BooleanSupplier showingSettings, BooleanSupplier isOpen, Runnable openSettings, Runnable close) {}

    TopTab active() {
        if (configs.active.getAsBoolean()) return TopTab.CONFIGS;
        if (cosmetics.active.getAsBoolean()) return TopTab.COSMETICS;
        if (chat.active.getAsBoolean()) return TopTab.CHAT;
        return details.showingSettings.getAsBoolean() ? TopTab.SETTINGS : TopTab.MODS;
    }

    boolean moduleGridActive() {
        // A regular module detail still selects MODS but hides the search field.
        return active() == TopTab.MODS && !details.isOpen.getAsBoolean();
    }

    void request(TopTab tab) {
        // MODS also acts as Back from a regular module. Checking the detail can close a locked module.
        if (tab == active() && (tab != TopTab.MODS || !details.isOpen.getAsBoolean())) return;
        open(tab);
    }

    /** Direct opens can refresh an already active panel. Only tab clicks suppress reselection. */
    void open(TopTab tab) {
        Objects.requireNonNull(tab);
        if (tab != TopTab.SETTINGS) details.close.run();
        if (tab != TopTab.CONFIGS) configs.close.run();
        if (tab != TopTab.COSMETICS) cosmetics.close.run();
        if (tab != TopTab.CHAT) chat.close.run();

        switch (tab) {
            case CONFIGS -> configs.open.run();
            case COSMETICS -> cosmetics.open.run();
            case CHAT -> chat.open.run();
            case SETTINGS -> details.openSettings.run();
            case MODS -> showAllModules.run();
        }
    }
}
