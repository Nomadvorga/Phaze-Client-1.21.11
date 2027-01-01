package vorga.phazeclient.implement.features.modules.hud;

import vorga.phazeclient.api.feature.module.ConnectionScoped;
import java.util.ArrayDeque;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;

public final class ComboCounterHud extends RectHudModule implements ConnectionScoped {
    private static final long TIMEOUT_NANOS = 5_000_000_000L;
    private static final ComboCounterHud INSTANCE = new ComboCounterHud();

    public static ComboCounterHud getInstance() {
        return INSTANCE;
    }


    public final BooleanSetting reverseOrder = new BooleanSetting("Reverse Order", "Show value before label, e.g. \"3 Combo\" instead of \"Combo 3\"").setValue(false);

    private int combo = 0;
    private static final long CONFIRM_NANOS = 1_000_000_000L;
    private record Attempt(int target, long time) {}
    private final ArrayDeque<Attempt> pending = new ArrayDeque<>();
    private int lastTarget;
    private boolean wasHit = false;
    private long lastHitNanos;

    private ComboCounterHud() {
        super("combo_counter_hud", "Combo Counter", 100.0f, 50.0f, 1.0f);
        setupTextPanel(46, 62);
        setup(new SectionSetting("Format"), reverseOrder);
    }

    public void onAttack(int target) {
        expireIfIdle();
        pending.addLast(new Attempt(target, System.nanoTime()));
    }

    public void onMeleeDamage(int target) {
        expireIfIdle();
        var attempts = pending.iterator();
        while (attempts.hasNext()) {
            if (attempts.next().target() != target) continue;
            attempts.remove();
            recordHit(target);
            return;
        }
    }

    private void recordHit(int target) {
        if (combo == 0 || lastTarget != target) {
            combo = 0;
            lastTarget = target;
            wasHit = false;
        }
        combo++;
        lastHitNanos = System.nanoTime();
    }

    public void onHitByEnemy() {
        resetCombo();
        wasHit = true;
        lastHitNanos = System.nanoTime();
    }

    public void expireIfIdle() {
        if (pending.isEmpty() && combo == 0 && !wasHit) return;
        long now = System.nanoTime();
        while (!pending.isEmpty() && now - pending.getFirst().time() >= CONFIRM_NANOS) pending.removeFirst();
        if (now - lastHitNanos >= TIMEOUT_NANOS) {
            combo = 0;
            wasHit = false;
        }
    }

    public void resetCombo() {
        combo = 0;
        pending.clear();
        wasHit = false;
    }

    public String getComboText() {
        expireIfIdle();
        if (combo == 0 && !wasHit) {
            return "No Combo";
        }

        return reverseOrder.isValue() ? combo + " Combo" : "Combo " + combo;
    }

    public int getCombo() {
        expireIfIdle();
        return combo;
    }

    @Override
    public String getDescription() {
        return "Counts combo hits until enemy hits back";
    }

    @Override
    public String getIcon() {
        return "combo_counter_hud.png";
    }

    @Override
    public float getIconSize() {
        return 21.0F;
    }

    @Override
    public void resetConnectionState() {
        resetCombo();
    }
}
