package vorga.phazeclient.implement.features.modules.input;

import vorga.phazeclient.api.feature.module.ConnectionScoped;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.DeathScreen;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.api.feature.module.setting.implement.TextSetting;

public final class AutoRespawn extends Module implements ConnectionScoped {
    private static final AutoRespawn INSTANCE = new AutoRespawn();

    public final SectionSetting generalSection = new SectionSetting("General");
    public final BooleanSetting commandToggle = new BooleanSetting("command_enabled", "Command", "Send a command after the auto-respawn completes")
            .setValue(false);
    public final TextSetting commandText = new TextSetting("command_text", "Command", "Command to send after respawn (leading slash optional)")
            .setText("home")
            .visible(commandToggle::isValue);

    private ClientPlayNetworkHandler pendingConnection;

    private boolean respawnRequested = false;

    private AutoRespawn() {
        super("auto_respawn", "Auto Respawn", ModuleCategory.UTILITIES);
        commandToggle.setLocalizationKeys("control.auto_respawn.command_enabled.name",
                "control.auto_respawn.command_enabled.description");
        commandText.setLocalizationKeys("control.auto_respawn.command_text.name",
                "control.auto_respawn.command_text.description");
        commandToggle.setFullWidth(true);
        commandText.setFullWidth(true);
        setup(generalSection, commandToggle, commandText);

        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    public static AutoRespawn getInstance() {
        return INSTANCE;
    }

    @Override
    public String getDescription() {
        return "Automatically respawns and optionally runs a command after death";
    }

    @Override
    public String getIcon() {
        return "auto_respawn.png";
    }

    @Override
    public float getIconSize() {
        return 21.0F;
    }

    @Override
    public void deactivate() {

        pendingConnection = null;
        respawnRequested = false;
    }

    private void tick(MinecraftClient mc) {
        if (mc == null || mc.player == null || mc.world == null || !isEnabled()) {
            deactivate();
            return;
        }

        boolean onDeathScreen = mc.currentScreen instanceof DeathScreen;

        if (onDeathScreen) {
            if (!respawnRequested) {
                mc.player.requestRespawn();

                mc.setScreen(null);
                respawnRequested = true;
                pendingConnection = commandToggle.isValue() ? mc.getNetworkHandler() : null;
            }
            return;
        }

        respawnRequested = false;
        if (pendingConnection == null) return;
        if (!commandToggle.isValue() || mc.getNetworkHandler() != pendingConnection) {
            pendingConnection = null;
            return;
        }
        if (mc.player.isAlive()) {
            ClientPlayNetworkHandler connection = pendingConnection;
            pendingConnection = null;
            String raw = commandText.getText();
            if (raw == null) {
                return;
            }
            String cleaned = raw.trim();
            if (cleaned.startsWith("/")) {
                cleaned = cleaned.substring(1).trim();
            }
            if (!cleaned.isEmpty()) {
                connection.sendChatCommand(cleaned);
            }
        }
    }

    @Override
    public void resetConnectionState() {
        deactivate();
    }
}
