package vorga.phazeclient.api.feature.module.setting.implement;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;

/** Input hints only. Loading and restoring a value must never round it to a UI step. */
@Setter(AccessLevel.PACKAGE)
public final class SliderInput {
    @Getter private float step = 0.1F;
    @Getter private float snapTarget;
    @Getter private float snapRadius;
    @Getter private boolean integer;
    private Runnable beginAdjustment;
    private Runnable endAdjustment;

    public float applySnap(float raw) {
        return snapRadius > 0.0F && Math.abs(raw - snapTarget) <= snapRadius ? snapTarget : raw;
    }

    public void beginAdjustment() {
        if (beginAdjustment != null) beginAdjustment.run();
    }

    public void endAdjustment() {
        if (endAdjustment != null) endAdjustment.run();
    }
}
