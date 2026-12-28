package vorga.phazeclient.implement.features.modules.hud;

import vorga.phazeclient.api.feature.module.ConnectionScoped;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;
import vorga.phazeclient.api.feature.module.setting.implement.BindSetting;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ButtonSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ColorSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SelectSetting;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.implement.features.modules.overlay.TotemTracker;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** The panel can show inventory or pops. Player labels always use confirmed pops. */
public final class TotemCounterHud extends RectHudModule implements HudContent, ConnectionScoped {
    private static final TotemCounterHud INSTANCE = new TotemCounterHud();
    private static final Bounds ICON = new Bounds(24, 24);
    private static final int[] LEVELS = {0xFFFF5555, 0xFFFFAA00, 0xFFFFFF55, 0xFF00AA00, 0xFF55FF55};

    public static TotemCounterHud getInstance() { return INSTANCE; }

    public final SelectSetting mode = new SelectSetting("Totem HUD Type", "Count remaining totems or your own activations since respawn")
            .value("Count", "Pops").selected("Count");
    public final BooleanSetting iconMode = new BooleanSetting("Icon Mode", "Draw the number over a totem").setValue(true);
    public final BooleanSetting countColor = new BooleanSetting("Count Color", "Color the number by remaining or used totems").setValue(true);
    public final BooleanSetting showForSelf = new BooleanSetting("Show For Self", "Include your pops in Tab and on your nametag").setValue(true);
    public final BooleanSetting showTabList = new BooleanSetting("Show In Tab", "Show totem pops next to names in the player list").setValue(true);
    public final BooleanSetting showNametag = new BooleanSetting("Show On Nametags", "Show totem pops on player nametags").setValue(true);
    public final BooleanSetting separateNametag = new BooleanSetting("Separate Nametag", "Put pops on their own line").setValue(false)
            .visible(showNametag::isValue);
    public final BooleanSetting renderFirst = new BooleanSetting("Render First", "Place the separate counter above the name and ping").setValue(false)
            .visible(() -> showNametag.isValue() && separateNametag.isValue());
    public final BooleanSetting showPrefix = new BooleanSetting("Show Prefix", "Include the totem label on nametags and the text panel").setValue(false)
            .visible(() -> showNametag.isValue() || !iconMode.isValue());
    public final BooleanSetting flip = new BooleanSetting("Flip", "Put pops after names and numbers before the totem label").setValue(false);
    public final ColorSetting prefixColor = new ColorSetting("Prefix Color", "Color for the totem label")
            .value(0xFFFFFF55).noAlpha().visible(() -> showPrefix.isVisible() && showPrefix.isValue());
    public final BindSetting resetKey = new BindSetting("Reset Counters Keybind", "Clear all tracked totem pops in game")
            .setKey(GLFW.GLFW_KEY_UNKNOWN);
    public final ButtonSetting resetCounters = new ButtonSetting("Reset Counters", "Clear totem pops for every player, including Totem Tracker")
            .buttonCaption("setting.reset", "Reset").setRunnable(this::resetWithFeedback);

    private WeakReference<ClientPlayerEntity> owner = new WeakReference<>(null);
    private final Map<UUID, Integer> pops = new HashMap<>();
    private UUID localId;
    private int remaining;
    private ItemStack icon;
    private Text label;
    private int labelX, labelY;

    private TotemCounterHud() {
        super("totem_counter_hud", "Totem Counter", 0, 0, 1);
        removeSetting(textColor);
        setup(new SectionSetting("Totems"), mode, iconMode, countColor, textColor,
                new SectionSetting("Players"), showForSelf, showTabList, showNametag, separateNametag, renderFirst,
                new SectionSetting("Formatting"), flip, showPrefix, prefixColor,
                new SectionSetting("Counter Reset"), resetKey, resetCounters);
        pair(countColor, textColor);
        pair(showForSelf, showTabList);
        pair(showNametag, separateNametag);
        pair(showPrefix, prefixColor);
        textColor.visible(() -> !countColor.isValue());
        showBrackets.setDefaultValue(true);
        showBrackets.reset();
        showBrackets.visible(() -> !iconMode.isValue() && !background.isValue());
        setupTextPanel(50, 64, 80);
        fixedWidth.visible(this::textBox);
        fixedHeight.visible(this::textBox);
        panelWidth.visible(() -> textBox() && fixedWidth.isValue());
        panelHeight.visible(() -> textBox() && fixedHeight.isValue());
    }

    @Override public String getIcon() { return "totem_counter_hud.png"; }
    @Override public String getDescription() { return "Shows your totems and tracks player activations in Tab and on nametags"; }

    private boolean textBox() { return !iconMode.isValue() && background.isValue(); }

    private void syncPlayer(ClientPlayerEntity player) {
        if (player == null) {
            deactivate();
            return;
        }
        if (!owner.refersTo(player)) {
            owner = new WeakReference<>(player);
            localId = player.getUuid();
            pops.remove(localId);
            remaining = 0;
        }
        if (!player.isAlive()) pops.remove(localId);
    }

    public void recordPop(MinecraftClient client, UUID playerId) {
        if (!isEnabled() || client.player == null) return;
        syncPlayer(client.player);
        pops.merge(playerId, 1, Integer::sum);
    }

    public void onInput(int key, int action) {
        if (action != GLFW.GLFW_PRESS || key < 0 || key != resetKey.getKey() || !isEnabled()) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player != null && client.currentScreen == null && client.isWindowFocused()) resetWithFeedback();
    }

    private void resetWithFeedback() {
        clearCounters();
        var player = MinecraftClient.getInstance().player;
        if (player != null) player.sendMessage(Text.literal(Lang.t("setting.totem_counters_reset")), false);
    }

    public void clearCounters() {
        pops.clear();
        TotemTracker.getInstance().resetAll();
    }

    @Override public void tickHud(MinecraftClient client) {
        syncPlayer(client.player);
        remaining = client.player == null ? 0 : client.player.getInventory().count(Items.TOTEM_OF_UNDYING);
    }

    @Override public void deactivate() {
        owner.clear();
        localId = null;
        pops.clear();
        remaining = 0;
    }

    static int levelColor(int amount, boolean used) {
        int level = Math.clamp((amount - 1) / 2, 0, LEVELS.length - 1);
        return LEVELS[used ? LEVELS.length - 1 - level : level];
    }

    private Text countText(int amount, boolean used, boolean withLabel) {
        int rgb = countColor.isValue() ? levelColor(amount, used) : textColor.getColor();
        var digits = Text.literal(Integer.toString(used ? -amount : amount)).withColor(rgb & 0xFFFFFF);
        if (!withLabel) return digits;
        int prefix = prefixColor.getColor() & 0xFFFFFF;
        if (flip.isValue()) return digits.append(Text.literal(amount == 1 ? " Totem" : " Totems").withColor(prefix));
        return Text.literal("Totems: ").withColor(prefix).append(digits);
    }

    Text format(int amount, boolean used) {
        Text value = countText(amount, used, !iconMode.isValue() && showPrefix.isValue());
        if (iconMode.isValue() || background.isValue() || !showBrackets.isValue()) return value;
        int edge = bracketColor.getColor() & 0xFFFFFF;
        return Text.literal("[").withColor(edge).append(value).append(Text.literal("]").withColor(edge));
    }

    private Text playerCount(UUID id, boolean withLabel) {
        if (pops.isEmpty() || (!showForSelf.isValue() && id.equals(localId))) return null;
        Integer count = pops.get(id);
        return count == null || !isEnabled() ? null : countText(count, true, withLabel);
    }

    public Text nametagCount(UUID id) {
        return showNametag.isValue() ? playerCount(id, showPrefix.isValue()) : null;
    }

    public Text decorateTab(Text name, UUID id) {
        return showTabList.isValue() ? inline(name, playerCount(id, false)) : name;
    }

    public Text inline(Text name, Text count) {
        if (count == null || name == null) return name;
        Text divider = Text.literal(" | ").withColor(0xAAAAAA);
        return flip.isValue() ? Text.empty().append(name).append(divider).append(count)
                : Text.empty().append(count).append(divider).append(name);
    }

    @Override public Bounds measure(MinecraftClient client, boolean editing) {
        if (client.player == null && !editing) return null;
        boolean used = mode.isSelected("Pops");
        label = format(used ? pops.getOrDefault(localId, 0) : remaining, used);
        int width = client.textRenderer.getWidth(label);
        int height = client.textRenderer.fontHeight;
        if (iconMode.isValue()) {
            labelX = Math.max(0, ICON.width() - width - 2);
            labelY = ICON.height() - height - 1;
            return ICON;
        }
        Bounds box = new Bounds(Math.round(textPanelWidth(width)), Math.round(textPanelHeight(height)));
        labelX = Math.round(textPanelX(box.width(), width));
        labelY = (box.height() - height + 1) / 2;
        return box;
    }

    @Override public void paint(DrawContext ctx, MinecraftClient client, boolean editing) {
        if (iconMode.isValue()) {
            if (icon == null) icon = Items.TOTEM_OF_UNDYING.getDefaultStack();
            ctx.drawItem(icon, 4, 4);
        }
        ctx.drawText(client.textRenderer, label, labelX, labelY, 0xFFFFFFFF, textShadow.isValue());
    }

    @Override
    public void resetConnectionState() {
        deactivate();
    }
}
