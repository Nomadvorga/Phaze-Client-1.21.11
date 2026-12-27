package vorga.phazeclient.implement.features.modules.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import vorga.phazeclient.api.feature.module.ConnectionScoped;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SelectSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ValueSetting;

import java.util.Locale;

public final class MovementSpeedHud extends RectHudModule implements ConnectionScoped {
    private static final MovementSpeedHud INSTANCE = new MovementSpeedHud();

    public static MovementSpeedHud getInstance() {
        return INSTANCE;
    }

    public final BooleanSetting onlyUseGroundSpeed = new BooleanSetting("Only Use Ground Speed", "Only count horizontal speed").setValue(false);
    public final SelectSetting roundTo = new SelectSetting("Round To", "Decimal places for speed display")
            .value("Nearest", "1 Decimal", "2 Decimals", "3 Decimals")
            .selected("2 Decimals");

    public final BooleanSetting reverseOrder = new BooleanSetting("Reverse Order", "Add \"Speed:\" prefix instead of just \"X m/s\"").setValue(false);

    public final BooleanSetting useAverageVelocity = new BooleanSetting("Use Average Velocity", "Smooth changes in speed").setValue(false);
    public final ValueSetting averagingPeriod = new ValueSetting("Averaging Period", "Speed samples per second")
            .range(1, 50).setValue(8).visible(useAverageVelocity::isValue);
    private final MovementSpeedFilter filter = new MovementSpeedFilter();
    private ClientWorld sampledWorld;
    private ClientPlayerEntity sampledPlayer;
    private int formattedUnits;
    private boolean formattedPrefix;
    private int formattedScale;
    private String formattedText;
    private Locale formattedLocale;

    private MovementSpeedHud() {
        super("movement_speed_hud", "Movement Speed", 22.0f, 510.0f, 1.0f);
        setupTextPanel();
        setup(new SectionSetting("Format"), roundTo, reverseOrder,
                new SectionSetting("Speed"), onlyUseGroundSpeed, useAverageVelocity, averagingPeriod);
        pair(useAverageVelocity, averagingPeriod);
    }

    @Override
    public String getDescription() {
        return "Shows current movement speed";
    }

    @Override
    public String getIcon() {
        return "movement_speed.png";
    }

    @Override
    public float getIconSize() {
        return 21.0F;
    }

    public String getSpeedText(MinecraftClient client, long nowNanos) {
        ClientPlayerEntity player = client.player;
        if (player == null || client.world == null) {
            resetConnectionState();
            return "0.00 m/s";
        }
        if (sampledPlayer != player || sampledWorld != client.world) {
            filter.reset();
            sampledPlayer = player;
            sampledWorld = client.world;
        }
        int rate = useAverageVelocity.isValue() ? Math.max(1, averagingPeriod.getInt()) : 0;
        double speed = filter.sample(nowNanos, player.age, client.getRenderTickCounter().getTickProgress(false),
                onlyUseGroundSpeed.isValue(), rate, player.lastX, player.lastY, player.lastZ,
                player.getX(), player.getY(), player.getZ());
        return formatSpeed(speed);
    }

    private String formatSpeed(double speed) {
        int scale = switch (roundTo.getSelected()) {
            case "Nearest" -> 1;
            case "1 Decimal" -> 10;
            case "2 Decimals" -> 100;
            default -> 1000;
        };
        // Compare in m/s so binary multiplication cannot move a decimal tie such as 1.005 down.
        int units = (int) (speed * scale);
        if (speed >= (units + 0.5) / scale) units++;
        boolean prefix = reverseOrder.isValue();
        Locale locale = Locale.getDefault(Locale.Category.FORMAT);
        if (units == formattedUnits && prefix == formattedPrefix && scale == formattedScale
                && locale.equals(formattedLocale)) return formattedText;
        String format = switch (scale) {
            case 1 -> "%.0f m/s";
            case 10 -> "%.1f m/s";
            case 100 -> "%.2f m/s";
            default -> "%.3f m/s";
        };
        formattedText = String.format(locale, prefix ? "Speed: " + format : format, speed);
        formattedScale = scale;
        formattedPrefix = prefix;
        formattedLocale = locale;
        formattedUnits = units;
        return formattedText;
    }

    @Override
    public void resetConnectionState() {
        filter.reset();
        sampledPlayer = null;
        sampledWorld = null;
    }

    @Override
    public void deactivate() {
        resetConnectionState();
    }
}
