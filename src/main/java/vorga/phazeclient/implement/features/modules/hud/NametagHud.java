package vorga.phazeclient.implement.features.modules.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.glfw.GLFW;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.api.feature.module.setting.implement.BindSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ColorSetting;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;

public final class NametagHud extends RectHudModule {
    private static final NametagHud INSTANCE = new NametagHud();

    private static final float CUSTOM_PRESET_MAX_ALPHA = 0.25F;

    public final BooleanSetting nametagTextShadow = new BooleanSetting("Nametag Text Shadow", "Shadow for nametag text").setValue(false);
    public final BooleanSetting thirdPersonNametag = new BooleanSetting("Third Person Nametag", "Render nametag in third person").setValue(true);
    public final BooleanSetting toggleMessage = new BooleanSetting("Toggle Message", "Display toggle message for nametags").setValue(true);
    public final BooleanSetting hideInF1 = new BooleanSetting("Hide in F1", "Hide nametags in F1 mode").setValue(false);
    public final BooleanSetting replaceOwnNameColor = new BooleanSetting("Replace Own Name Color", "Replace own nametag text color").setValue(false);
    public final ColorSetting ownColor = new ColorSetting("Own Nametag Color", "Color of your name above your player")
            .value(0xFFFFFFFF).noAlpha().visible(replaceOwnNameColor::isValue);
    public final BindSetting toggleAll = new BindSetting("Toggle Nametags", "Show or hide every nametag").setKey(GLFW.GLFW_KEY_UNKNOWN);
    public final BindSetting togglePlayers = new BindSetting("Toggle Player Nametags", "Show or hide player names").setKey(GLFW.GLFW_KEY_UNKNOWN);
    private boolean hideAll, hidePlayers;

    public static NametagHud getInstance() {
        return INSTANCE;
    }

    private NametagHud() {
        super("nametag_hud", "Nametag", 22.0f, 408.0f, 1.0f);

        backgroundOpacity.setDefaultValue(100f);
        backgroundOpacity.setValue(100).visible(background::isValue);
        clearSettings();
        setup(mainSection, thirdPersonNametag, hideInF1,
                new SectionSetting("Hotkeys"), toggleAll, togglePlayers, toggleMessage,
                new SectionSetting("Name"), nametagTextShadow, textColor, replaceOwnNameColor, ownColor,
                new SectionSetting("Background Settings"), background, backgroundPreset, customBackgroundColor,
                colorBrightness, backgroundOpacity, backgroundBlurRadius);
        pair(toggleAll, togglePlayers);
        pair(nametagTextShadow, textColor);
        pair(replaceOwnNameColor, ownColor);
        pair(colorBrightness, backgroundOpacity);
    }

    public Text styleName(Text original, boolean self) {
        if (!isEnabled()) return original;
        if (self && replaceOwnNameColor.isValue()) {
            String name = MinecraftClient.getInstance().player.getGameProfile().name();
            if (TabEditor.containsWord(original.getString(), name)) {
                return TabEditor.recolor(original, name, ownColor.getColor() & 0xFFFFFF);
            }
        }
        return original.copy().withColor(textColor.getColor() & 0xFFFFFF);
    }

    public void onKey(int key) {
        if (!isEnabled() || key < 0) return;
        if (toggleAll.getKey() == key) {
            hideAll = !hideAll;
            notifyToggle(hideAll ? Lang.t("setting.nametags_hidden") : Lang.t("setting.nametags_visible"));
        } else if (togglePlayers.getKey() == key) {
            hidePlayers = !hidePlayers;
            notifyToggle(hidePlayers ? Lang.t("setting.player_nametags_hidden") : Lang.t("setting.player_nametags_visible"));
        }
    }

    private void notifyToggle(String message) {
        var player = MinecraftClient.getInstance().player;
        if (toggleMessage.isValue() && player != null) player.sendMessage(Text.literal(message), false);
    }

    public boolean shouldHide(boolean player) {
        return isEnabled() && (hideAll || (player && hidePlayers)
                || (hideInF1.isValue() && MinecraftClient.getInstance().options.hudHidden));
    }

    @Override
    public void deactivate() {
        hideAll = hidePlayers = false;
        super.deactivate();
    }

    @Override
    public int getResolvedBackgroundColor(MinecraftClient client) {
        if (isVanillaPreset()) {

            int alpha = MathHelper.clamp(Math.round(255.0F * CUSTOM_PRESET_MAX_ALPHA * backgroundOpacity.getValue() / 100f), 0, 255);
            return alpha << 24;
        }

        int parentColor = super.getResolvedBackgroundColor(client);
        int parentAlpha = (parentColor >>> 24) & 0xFF;
        int scaledAlpha = MathHelper.clamp(Math.round(parentAlpha * CUSTOM_PRESET_MAX_ALPHA), 0, 255);
        return (scaledAlpha << 24) | (parentColor & 0x00FFFFFF);
    }

    @Override
    public String getDescription() {
        return "Nametag options HUD";
    }

    @Override
    public String getIcon() {
        return "nametag_hud.png";
    }

    @Override
    public float getIconSize() {
        return 21.0F;
    }
}
