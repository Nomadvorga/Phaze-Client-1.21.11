package vorga.phazeclient.implement.features.modules.chat;

import vorga.phazeclient.api.feature.module.ConnectionScoped;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.world.World;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SelectSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ValueSetting;

import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Map;

public final class AutoGG extends Module implements ConnectionScoped {
    private static final AutoGG INSTANCE = new AutoGG();

    private static final long ATTACK_TIMEOUT_MS = 5000L;

    public final SectionSetting generalSection = new SectionSetting("General");

    public final SelectSetting message = new SelectSetting(
            "Message",
            "Phrase to send in chat after a kill"
    ).value("gg", "GG").selected("GG");

    public final ValueSetting delayMs = new ValueSetting(
            "Delay (ms)",
            "Delay before the message is sent after a kill is detected"
    ).range(0, 3000).step(50).setValue(500);

    private final Map<PlayerEntity, Long> recentlyAttacked = new IdentityHashMap<>();
    private World pendingWorld;
    private long pendingSendAt = 0L;

    private AutoGG() {
        super("auto_gg", "Auto GG", ModuleCategory.OTHER);
        message.setFullWidth(true);
        delayMs.setFullWidth(true);
        setup(generalSection, message, delayMs);

        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    public static AutoGG getInstance() {
        return INSTANCE;
    }

    @Override
    public String getDescription() {
        return "Sends 'gg' or 'GG' in chat automatically after killing another player";
    }

    @Override
    public String getIcon() {
        return "auto_gg.png";
    }

    @Override
    public float getIconSize() {
        return 28.35F;
    }

    @Override
    public float getIconOffsetY() {
        return -2.0F;
    }

    @Override
    public void deactivate() {
        recentlyAttacked.clear();
        pendingWorld = null;
        pendingSendAt = 0L;
    }

    public void recordAttack(PlayerEntity target) {
        if (!isEnabled() || target == null || !target.isAlive()) {
            return;
        }
        recentlyAttacked.put(target, System.currentTimeMillis());
    }

    private void tick(MinecraftClient mc) {
        if (pendingWorld == null && recentlyAttacked.isEmpty()) return;
        if (mc == null || mc.player == null || mc.world == null || mc.getNetworkHandler() == null || !isEnabled()) {
            deactivate();
            return;
        }
        long now = System.currentTimeMillis();
        if (pendingWorld != mc.world) pendingWorld = null;
        if (pendingWorld != null && now >= pendingSendAt) {
            pendingWorld = null;
            String phrase = message.getSelected();
            mc.getNetworkHandler().sendChatMessage(phrase == null || phrase.isEmpty() ? "GG" : phrase);
        }

        // Both attackEntity and END_CLIENT_TICK run on the game thread.
        Iterator<Map.Entry<PlayerEntity, Long>> iter = recentlyAttacked.entrySet().iterator();
        while (iter.hasNext()) {
            var entry = iter.next();
            PlayerEntity player = entry.getKey();
            if (now - entry.getValue() > ATTACK_TIMEOUT_MS || player.getEntityWorld() != mc.world) {
                iter.remove();
                continue;
            }
            boolean killed = confirmedDeath(player.getHealth(), player.getRemovalReason());
            if (killed && pendingWorld == null) {
                pendingSendAt = now + Math.max(0L, (long) delayMs.getValue());
                pendingWorld = mc.world;
            }
            if (killed || player.isRemoved()) iter.remove();
        }
    }

    static boolean confirmedDeath(float health, Entity.RemovalReason removal) {
        return health <= 0 || removal == Entity.RemovalReason.KILLED;
    }

    @Override
    public void resetConnectionState() {
        deactivate();
    }
}
