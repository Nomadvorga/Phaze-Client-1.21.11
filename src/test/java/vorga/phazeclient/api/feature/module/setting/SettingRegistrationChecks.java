package vorga.phazeclient.api.feature.module.setting;

import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ButtonSetting;
import vorga.phazeclient.api.feature.module.setting.implement.GroupSetting;
import vorga.phazeclient.api.feature.module.setting.implement.MultiColorSetting;
import vorga.phazeclient.api.feature.module.setting.implement.MultiSelectSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SelectSetting;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

public final class SettingRegistrationChecks {
    public static void main(String[] args) {
        reservedKeys();
        exactLookup();
        paletteOwnership();
        sharedChildren();
        paletteDeclaration();
        fixedChoices();
        dynamicChoices();
        rowLayout();
        presentationMetadata();
        System.out.println("Setting registration, choice and layout checks passed");
    }

    private static void reservedKeys() {
        var repository = new SettingRepository("example");
        var first = new BooleanSetting("Background", "");
        for (String key : List.of("enabled", "bind")) {
            reject(IllegalStateException.class, () -> repository.setup(first, new BooleanSetting(key, "")));
        }
        var nested = new GroupSetting("Inner", "", false).settings(new BooleanSetting("state", ""));
        reject(IllegalStateException.class, () -> repository.setup(first, new GroupSetting("Outer", "").settings(nested)));
        check(repository.settings().isEmpty() && first.getModuleContext() == null && first.getDefaultValue() == null
                && first.getNameTranslationKey() == null && nested.getModuleContext() == null, "Partial registration");
        repository.setup(first, new BooleanSetting("Enabled", ""), new BooleanSetting("state", ""),
                new ButtonSetting("bind", ""), new SectionSetting("enabled"),
                new GroupSetting("Group", "").settings(new BooleanSetting("enabled", ""),
                        new BooleanSetting("bind", ""), new SectionSetting("state")));
    }

    private static void exactLookup() {
        var repository = new SettingRepository("example");
        var header = new SectionSetting("Title");
        var control = new BooleanSetting("Title", "Renamed", "");
        repository.setup(header);
        check(repository.getByConfigId("Title") == header, "Standalone section lookup");
        repository.setup(new ButtonSetting("Title", ""), control);
        check(repository.getByConfigId("Title") == control && repository.getByConfigId("title") == null
                && repository.get("Renamed") == control, "Section shadows a persisted ID");
    }

    private static void paletteOwnership() {
        var repository = new SettingRepository("example");
        var group = new GroupSetting("First", "");
        var palette = new MultiColorSetting("Palette", "").colors("One", "Two");
        palette.getColor2().setModuleContext("other");
        reject(IllegalStateException.class, () -> repository.setup(group, palette));
        check(repository.settings().isEmpty() && group.getModuleContext() == null && group.getDefaultValue() == null
                && palette.getModuleContext() == null && palette.getColor1().getModuleContext() == null
                && palette.getColor1().getDefaultColor() == null, "Palette conflict sealed earlier controls");
        palette.colors("state", "state"); // Palette entries are positional, never object keys.
        repository.setup(group.settings(palette));
        reject(IllegalStateException.class, () -> repository.setup(palette.getColor1()));
    }

    private static void sharedChildren() {
        var repository = new SettingRepository("example");
        var child = new BooleanSetting("Option", "");
        var a = new GroupSetting("A", "").settings(child);
        var b = new GroupSetting("B", "").settings(child);
        reject(NullPointerException.class, () -> a.settings(new SectionSetting("New"), null));
        check(a.getSubSettings().equals(List.of(child)), "Partial child declaration");
        reject(IllegalStateException.class, () -> repository.setup(a, b));
        check(child.getModuleContext() == null, "An aliased child was bound");
        repository.setup(a);
        reject(IllegalStateException.class, () -> repository.setup(b));
        check(repository.settings().equals(List.of(a)) && b.getModuleContext() == null, "Existing tree changed");
        repository.clearSettings();
        repository.setup(a, new GroupSetting("B", "").settings(new BooleanSetting("Option", "")));
        var cycle = new GroupSetting("Cycle", "");
        cycle.settings(cycle);
        reject(IllegalStateException.class, () -> repository.setup(cycle));
    }

    private static void paletteDeclaration() {
        var visible = new AtomicBoolean();
        var palette = new MultiColorSetting("Palette", "").visible(visible::get).colors("A", "B");
        palette.setSelectedColorIndex(1);
        palette.captureDefault();
        var old = palette.getColors();
        reject(IllegalArgumentException.class, () -> palette.colors("New", " "));
        check(old.equals(palette.getColors()) && palette.getSelectedColorIndex() == 1, "Partial palette replacement");
        check(!palette.getColor1().isVisible(), "Visibility set before colors was ignored");
        visible.set(true);
        check(palette.getColor2().isVisible(), "Palette visibility was cached");
        palette.setVisible(() -> false);
        check(!palette.getColor2().isVisible(), "Direct visibility update was ignored");
        palette.colors("Only");
        palette.reset();
        palette.setVisible(null);
        check(palette.getColor1().isVisible() && palette.getSelectedColorIndex() == 0, "Stale palette state");
    }

    private static void fixedChoices() {
        var hand = new SelectSetting("Hand", "").value("Left", "Right", "RIGHT", "right!");
        var multi = new MultiSelectSetting("Options", "").value("A", "a");
        multi.setOptionLocalizationKey("A", "choice.left");
        multi.setOptionLocalizationKey("a", "choice.right");
        multi.value("B", "A");
        check(multi.getOptionTranslationKey("a") == null && "choice.left".equals(multi.getOptionTranslationKey("A")),
                "Replacing options must retain keys only for surviving tokens");
        multi.value("A", "a");
        multi.restoreSelection(List.of("Future", "A", "Future"));
        reject(IllegalArgumentException.class, () -> hand.value("A", "A"));
        reject(IllegalArgumentException.class, () -> multi.setList(List.of("B", "B")));
        new SettingRepository("mouseclicker").setup(hand, multi);
        multi.setList(multi.getList());
        check("control.mouseclicker.hand.option.right".equals(hand.getOptionTranslationKey("Right"))
                && hand.getOptionTranslationKey("RIGHT") == null && hand.getOptionLabel("right!").equals("right!"),
                "A normalized scoped key replaced a distinct token");
        check(multi.getList().equals(List.of("A", "a")) && multi.getSelected().equals(List.of("A"))
                && multi.getSerializedSelection().equals(List.of("Future", "A", "Future")), "Profile tokens changed");
    }

    private static void dynamicChoices() {
        var events = new ArrayList<String>();
        var names = new SelectSetting("Names", "").value("Blue", "Red").onChange(events::add);
        names.setOptionLocalizationKey("Blue", "choice.right");
        reject(NullPointerException.class, () -> names.dynamicValues(() -> List.of("Other"), null));
        check(!names.hasDynamicValues() && names.getSelected().equals("Blue")
                && names.getOptionTranslationKey("Blue") != null, "Invalid fallback changed the declaration");
        names.dynamicValues(() -> List.of("Blue", "Red"), "Blue");
        new SettingRepository("example").setup(names);
        check(names.getSelectedLocalized().equals("Blue") && events.isEmpty(), "Dynamic name inherited a fixed key");
        names.setSelected("Red");
        check(events.equals(List.of("Red")), "Choice callback changed");
    }

    private static void rowLayout() {
        var layout = new SettingLayout();
        var left = new BooleanSetting("A", "");
        var right = new BooleanSetting("B", "");
        reject(IllegalArgumentException.class, () -> layout.pair(left, null));
        check(!layout.usesPairedRows(), "Invalid pair changed the layout");
        layout.enablePairedRows();
        right.setFullWidth(true);
        check(!layout.shareRow(left, right) && !layout.shareRow(left, left), "Invalid automatic pair");
        layout.pair(left, right);
        check(!layout.shareRow(right, left), "Full-width control was paired");
        right.setFullWidth(false);
        check(layout.shareRow(left, right), "Explicit pair lost after width change");
    }

    private static void presentationMetadata() {
        var width = new AtomicBoolean();
        var setting = new BooleanSetting("stable/key", "Caption", "Hint");
        setting.setFullWidthWhen(width::get);
        var section = new SectionSetting("section-id", "Caption");
        var repo = new SettingRepository("test");
        repo.setup(section, setting);
        check(!setting.presentation().isFullWidth(), "Width condition was ignored");
        width.set(true);
        check(setting.presentation().isFullWidth() && setting.isFullWidth(), "Width must be live");
        setting.setFullWidth(false);
        check(!setting.presentation().isFullWidth(), "Explicit width should supersede the condition");
        check(repo.getByConfigId("Caption") == null && repo.getByConfigId("stable/key") == setting
                && repo.getByConfigId("section-id") == section, "Labels leaked into profile identity");
        check(!section.isSaveToConfig() && section.getName().equals("Caption"), "Section label and ID");
        var button = new ButtonSetting("action", "Caption", "").buttonCaption("setting.add", "Add");
        repo.setup(button);
        reject(IllegalStateException.class, () -> button.buttonCaption("setting.reset", "Reset"));
        check(button.getButtonName().equals("Add"), "Failed update changed registered caption");
    }

    private static void reject(Class<? extends RuntimeException> expected, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException failure) {
            if (expected.isInstance(failure)) return;
            throw failure;
        }
        throw new AssertionError("Expected " + expected.getSimpleName());
    }

    private static void check(boolean result, String message) {
        if (!result) throw new AssertionError(message);
    }
}
