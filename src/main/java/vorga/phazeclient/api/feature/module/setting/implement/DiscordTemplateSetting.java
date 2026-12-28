package vorga.phazeclient.api.feature.module.setting.implement;

import vorga.phazeclient.api.system.discord.DiscordPresenceRenderer;

import java.util.List;

public final class DiscordTemplateSetting extends TextSetting {
    private static final String ALL_TOKENS = String.join(", ", DiscordPresenceRenderer.TOKENS);
    private List<String> completions = DiscordPresenceRenderer.TOKENS;
    private String available = ALL_TOKENS;

    public DiscordTemplateSetting(String configKey, String label, String initialText) {
        super(configKey, label, "Tab inside {} - variables. Shift+Tab - previous. Available: "
                + ALL_TOKENS
                + ". Fallback: {ping|--}. World name and coordinates require the Privacy options.");
        setText(initialText);
        setMax(96);
        setFullWidth(true);
    }

    public void setAvailableTokens(List<String> tokens) {
        completions = List.copyOf(tokens);
        available = String.join(", ", completions);
    }

    @Override
    public String getDescription() {
        return super.getDescription().replace(ALL_TOKENS, available);
    }

    @Override
    public List<String> getTabCompletions() {
        return completions;
    }
}
