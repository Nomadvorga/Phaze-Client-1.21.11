package vorga.phazeclient.implement.features.modules.chat;

import net.minecraft.entity.Entity.RemovalReason;

public final class AutoGGChecks {
    public static void main(String[] args) {
        check(!AutoGG.confirmedDeath(20, RemovalReason.UNLOADED_TO_CHUNK));
        check(!AutoGG.confirmedDeath(20, RemovalReason.CHANGED_DIMENSION));
        check(!AutoGG.confirmedDeath(20, RemovalReason.DISCARDED));
        check(AutoGG.confirmedDeath(0, null));
        check(AutoGG.confirmedDeath(1, RemovalReason.KILLED));
    }

    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
}
