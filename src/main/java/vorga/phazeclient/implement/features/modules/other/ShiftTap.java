package vorga.phazeclient.implement.features.modules.other;
import net.minecraft.client.MinecraftClient;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.setting.implement.*;
import vorga.phazeclient.base.util.ServerUtil;
import vorga.phazeclient.base.util.Lang;
public final class ShiftTap extends Module {
    private static final org.slf4j.Logger LOGGER =
            org.slf4j.LoggerFactory.getLogger("Phaze/ShiftTap");
    private static final ShiftTap INSTANCE = new ShiftTap();
    private static final int MIN_DURATION = 10;
    private static final int MAX_DURATION = 200;
    private static final long BLOCK_NOTIFY_INTERVAL_MS = 10000L;
    private long lastBlockNotifyMs = 0L;
    public final SectionSetting generalSection = new SectionSetting("General");
    public final ValueSetting sneakDuration = new ValueSetting("Sneak Duration", "Duration of sneak in milliseconds")
            .range(MIN_DURATION, MAX_DURATION)
            .setValue(50);

    private int remainingSamples;
    private int playerId;

    private ShiftTap() {
        super("shifttap", "Shift Tap", ModuleCategory.UTILITIES);
        sneakDuration.setFullWidth(true);
        setup(generalSection, sneakDuration);
    }
    public static ShiftTap getInstance() {
        return INSTANCE;
    }
    @Override
    public String getDescription() {
        return "Automatically taps shift for short duration";
    }
    @Override
    public String getIcon() {
        return "shifttap.png";
    }
    @Override
    public float getIconSize() {
        return 21.0F;
    }
    @Override
    public boolean isServerAllowed() {
        return ServerUtil.isShiftTapSupported();
    }

    public void triggerShiftTap() {
        var player = MinecraftClient.getInstance().player;
        if (!isEnabled() || player == null || player.isSpectator() || !isServerAllowed()) return;
        remainingSamples = Math.ceilDiv(sneakDuration.getInt(), 50);
        playerId = player.getId();
    }

    public boolean sampleSneak() {
        if (remainingSamples == 0) return false;
        var player = MinecraftClient.getInstance().player;
        if (player == null || playerId != player.getId() || player.isSpectator() || !isEnabled() || !isServerAllowed()) {
            deactivate();
            return false;
        }
        remainingSamples--;
        return true;
    }

    @Override
    public void deactivate() {
        remainingSamples = 0;
    }
}
