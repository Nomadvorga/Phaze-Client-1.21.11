package vorga.phazeclient.base.util;

import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import vorga.phazeclient.api.system.nametag.NametagBlurStorage;
import vorga.phazeclient.implement.features.modules.hud.NametagHud;
import vorga.phazeclient.implement.features.modules.hud.TotemCounterHud;
import vorga.phazeclient.implement.features.modules.overlay.TotemTracker;

public final class NametagTextDecorator {

    private NametagTextDecorator() {
    }

    public static Text decorate(Text original, float labelDistance) {
        return decorate(original, labelDistance, true);
    }

    public static Text decorate(Text original, float labelDistance, boolean playerLabel) {
        if (original == null) {
            return null;
        }
        Text text = NametagHud.getInstance().styleName(original, false);
        Text decorated = playerLabel ? prependBadgePadding(text) : text;

        if (decorated != null) {
            NametagBlurStorage.recordLabelDistance(decorated, labelDistance);
        }
        return decorated;
    }

    public static Text decoratePlayer(Text original, float distance, boolean self, PlayerEntity player, Text pops) {
        Text name = NametagHud.getInstance().styleName(original, self);
        if (pops != null) {
            var counter = TotemCounterHud.getInstance();
            if (!counter.separateNametag.isValue()) name = counter.inline(name, pops);
        } else if (player != null && !self) {
            name = appendTotemSuffix(name, player);
        }
        Text result = prependBadgePadding(name);
        NametagBlurStorage.recordLabelDistance(result, distance);
        return result;
    }

    private static Text appendTotemSuffix(Text original, PlayerEntity player) {
        TotemTracker tracker = TotemTracker.getInstance();
        if (tracker == null || !tracker.isEnabled() || !tracker.nametagSuffix.isValue()) {
            return original;
        }
        int count = tracker.getLossCount(player.getName().getString());
        if (count <= 0) {
            return original;
        }
        var decorated = original.copy();
        decorated.append(Text.literal(" | ").formatted(Formatting.GRAY));
        decorated.append(Text.literal("-" + count).formatted(Formatting.RED));
        return decorated;
    }

    private static Text prependBadgePadding(Text original) {
        String identity = PhazeBadgeUtil.extractNametagIdentity(original.getString());
        if (identity == null || !PhazeBadgeUtil.isPhazeUser(identity)) {
            return original;
        }
        return PhazeBadgeUtil.withBadge(original, PhazeBadgeUtil.isCodeBadgeUser(identity));
    }
}
