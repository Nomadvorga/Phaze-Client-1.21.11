package vorga.phazeclient.implement.menu.components.implement.settings.multiselect;

import vorga.phazeclient.api.feature.module.setting.implement.MultiSelectSetting;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.implement.menu.components.implement.settings.SettingLabel;
import vorga.phazeclient.implement.menu.components.implement.settings.SettingLabelState;
import vorga.phazeclient.implement.menu.font.GuiFonts;

import java.util.List;

public final class LocalizedSettingLabelChecks {
    public static void main(String[] args) {
        String previous = Lang.getActive();
        try {
            var setting = new MultiSelectSetting("fixed-id", "Editable label", "").value("original-token");
            setting.setLocalizationKeys("control.chat_helper.block_filtered_messages.name", null);
            setting.setOptionLocalizationKey("original-token", "choice.dynamic_compact");
            var stored = List.of("unavailable", "original-token");
            setting.restoreSelection(stored);
            var presentation = setting.presentation();
            var title = new SettingLabel();
            var font = GuiFonts.getSize(14);
            long start = 0;
            for (String locale : List.of(Lang.EN, Lang.RU, Lang.EN)) {
                Lang.setActive(locale);
                String name = presentation.localizedName();
                float measured = font.getStringWidth(name);
                float viewport = 48F;
                var state = title.state();
                state.layout(name, measured, viewport, 23.5F, start);
                check(state.isOverflowing() && state.offset(start) == 0F, "Translation starts at its left edge");
                state.updateHover(false, start);
                state.updateHover(true, start);
                float end = state.offset(start + SettingLabelState.TRAVEL_NANOS);
                check(Math.abs(end + viewport - measured) < 0.001F, "Full translated tail on hover");
                check(state.alphaAt(viewport + 1F, end) == 0F, "No text beyond the control");
                String option = presentation.localizedOption("original-token");
                check(option.equals(Lang.t("choice.dynamic_compact")), "Locale applied to fixed option");
                float optionWidth = font.getStringWidth(option);
                check(optionWidth > viewport && MultiSelectComponent.chipWidth(optionWidth, viewport) == viewport,
                        "Oversized chip and hit target stay in their column");
                check(MultiSelectComponent.chipWidth(10F, viewport) == 22F, "Short chip keeps its padding");
                check(setting.getConfigId().equals("fixed-id") && setting.getSerializedSelection().equals(stored),
                        "Language switch preserves the profile");
                start += SettingLabelState.TRAVEL_NANOS;
            }
            check(title.singleLine("first\nsecond\tthird\u2028fourth").equals("first second third fourth"),
                    "Translated control names remain one line");
        } finally {
            Lang.setActive(previous);
        }
        System.out.println("Localized setting label and chip checks passed");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
