package vorga.phazeclient.api.feature.module.setting.implement;

import vorga.phazeclient.api.system.discord.DiscordPresenceRenderer;
import vorga.phazeclient.base.util.Lang;

import java.util.List;

/** Ordinary text setting with a stable config key, short row label and opt-in Tab completion. */
public final class DiscordTemplateSetting extends TextSetting {
    private final String label;

    public DiscordTemplateSetting(String configKey, String label, String initialText) {
        super(configKey, "Tab inside {} - variables. Shift+Tab - previous. Available: "
                + String.join(", ", DiscordPresenceRenderer.TOKENS)
                + ". Fallback: {ping|--}. World name and coordinates require the Privacy options.");
        this.label = label;
        setText(initialText);
        setMax(96);
        setFullWidth(true);
    }

    @Override
    public String getName() {
        return Lang.translate(label);
    }

    @Override
    public List<String> getTabCompletions() {
        return DiscordPresenceRenderer.TOKENS;
    }
}
