package vorga.phazeclient.implement.features.modules.integration;

import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.DiscordTemplateSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SelectSetting;
import vorga.phazeclient.api.feature.module.setting.implement.TextSetting;
import vorga.phazeclient.core.Main;
import vorga.phazeclient.api.system.discord.DiscordPresenceRenderer;
public final class DiscordRpc extends Module {
    private static final DiscordRpc INSTANCE = new DiscordRpc();

    public final SectionSetting generalSection = new SectionSetting("General");
    public final SelectSetting templateContext = new SelectSetting(
            "Context", "Choose which Discord status templates to edit."
    ).value("Server", "Singleplayer", "Menu").selected("Server");
    public final TextSetting detailsTemplate = new DiscordTemplateSetting("Details", "Details", "Playing on {server}");
    public final TextSetting stateTemplate = new DiscordTemplateSetting("State", "State", "In {dimension} as {player}");
    public final TextSetting menuDetails = new DiscordTemplateSetting("Menu Details", "Details", "In the main menu");
    public final TextSetting menuState = new DiscordTemplateSetting("Menu State", "State", "Playing Phaze Client");
    public final TextSetting singleplayerDetails = new DiscordTemplateSetting("Singleplayer Details", "Details", "Playing Singleplayer");
    public final TextSetting singleplayerState = new DiscordTemplateSetting("Singleplayer State", "State", "In {dimension} as {player}");

    public final SectionSetting privacySection = new SectionSetting("Privacy");
    public final BooleanSetting showServerName = new BooleanSetting(
            "Show Server Name",
            "Allow {server} and {server_name} to include server information. When OFF, their values are empty."
    ).setValue(true);
    public final BooleanSetting showWorldName = new BooleanSetting(
            "Show World Name", "Allow {world_name} to include your singleplayer save name."
    ).setValue(false);
    public final BooleanSetting showCoordinates = new BooleanSetting(
            "Show Coordinates", "Allow {x}, {y} and {z} to include your position."
    ).setValue(false);

    public final SectionSetting timestampSection = new SectionSetting("Timestamp");
    public final SelectSetting elapsedMode = new SelectSetting(
            "Elapsed Time",
            "Session: time since the client launched. World: resets when you join a world. Off: no elapsed badge."
    ).value("Session", "World", "Off").selected("Session");

    private DiscordRpc() {
        super("discord_rpc", "Discord RPC", ModuleCategory.OTHER, true, false);
        templateContext.setFullWidth(true);
        templateContext.setSaveToConfig(false);
        for (TextSetting details : new TextSetting[]{detailsTemplate, menuDetails, singleplayerDetails}) {
            details.setLocalizationKeys("setting.details", "setting.description.discord_rpc.template");
        }
        for (TextSetting state : new TextSetting[]{stateTemplate, menuState, singleplayerState}) {
            state.setLocalizationKeys("setting.state", "setting.description.discord_rpc.template");
        }
        TextSetting[] templates = {detailsTemplate, stateTemplate, menuDetails, menuState,
                singleplayerDetails, singleplayerState};
        for (TextSetting template : templates) {
            template.onChange(value -> refreshPresence());
        }
        detailsTemplate.visible(() -> templateContext.isSelected("Server"));
        stateTemplate.visible(() -> templateContext.isSelected("Server"));
        singleplayerDetails.visible(() -> templateContext.isSelected("Singleplayer"));
        singleplayerState.visible(() -> templateContext.isSelected("Singleplayer"));
        menuDetails.visible(() -> templateContext.isSelected("Menu"));
        menuState.visible(() -> templateContext.isSelected("Menu"));
        showServerName.setFullWidth(true);
        showWorldName.setFullWidth(true);
        showCoordinates.setFullWidth(true);
        elapsedMode.setFullWidth(true);
        showServerName.onChange(this::refreshPrivacy);
        showWorldName.onChange(this::refreshPrivacy);
        showCoordinates.onChange(this::refreshPrivacy);
        elapsedMode.onChange(value -> refreshPresence());
        setup(generalSection, templateContext, detailsTemplate, stateTemplate,
                menuDetails, menuState, singleplayerDetails, singleplayerState,
                privacySection, showServerName, showWorldName, showCoordinates,
                timestampSection, elapsedMode);
        updateCompletions();
    }

    public static DiscordRpc getInstance() {
        return INSTANCE;
    }

    private static void refreshPresence() {
        Main main = Main.getExistingInstance();
        if (main != null && main.getDiscordManager() != null) {
            main.getDiscordManager().requestPresenceRefresh();
        }
    }

    private void updateCompletions() {
        var tokens = new DiscordPresenceRenderer.Privacy(showServerName.isValue(), showWorldName.isValue(),
                showCoordinates.isValue()).availableTokens();
        for (var setting : settings()) {
            if (setting instanceof DiscordTemplateSetting template) template.setAvailableTokens(tokens);
        }
    }

    private void refreshPrivacy(boolean enabled) {
        updateCompletions();
        Main main = Main.getExistingInstance();
        if (main == null || main.getDiscordManager() == null) return;
        if (enabled) main.getDiscordManager().requestPresenceRefresh();
        else main.getDiscordManager().requestPrivacyRefresh();
    }

    @Override
    public void activate() { refreshPresence(); }

    @Override
    public void deactivate() { refreshPresence(); }

    @Override
    public void setState(boolean state) {
        boolean previous = this.state;
        super.setState(state);
        if (previous != this.state) refreshPresence();
    }

    @Override
    public void setStateSilent(boolean state) {
        boolean previous = this.state;
        super.setStateSilent(state);
        if (previous != this.state) refreshPresence();
    }

    @Override
    public String getDescription() {
        return "Discord Rich Presence: separate menu, singleplayer and server templates";
    }

    @Override
    public String getIcon() {
        return "discord_rpc.png";
    }

    @Override
    public float getIconSize() {
        return 21.0F;
    }
}
