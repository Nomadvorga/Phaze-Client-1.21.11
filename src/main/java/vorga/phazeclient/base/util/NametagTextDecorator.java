package vorga.phazeclient.base.util;

import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import vorga.phazeclient.implement.features.modules.hud.NametagHud;
import vorga.phazeclient.implement.features.modules.hud.TotemCounterHud;
import vorga.phazeclient.implement.features.modules.overlay.TotemTracker;

public final class NametagTextDecorator {

    private NametagTextDecorator() {
    }

    public static Text decorate(Text original, boolean playerLabel) {
        if (original == null) {
            return null;
        }
        Text text = NametagHud.getInstance().styleName(original, false);
        return playerLabel ? prependBadgePadding(text) : text;
    }

    public static Text decoratePlayer(Text original, boolean self, PlayerEntity player, Text pops) {
        Text name = NametagHud.getInstance().styleName(original, self);
        if (pops != null) {
            var counter = TotemCounterHud.getInstance();
            if (!counter.separateNametag.isValue()) name = counter.inline(name, pops);
        } else if (player != null && !self) {
            name = appendTotemSuffix(name, player);
        }
        return prependBadgePadding(name);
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
