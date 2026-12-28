package vorga.phazeclient.api.feature.module.setting;

import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;

import java.util.IdentityHashMap;
import java.util.Map;

/** Row declarations belong to the owner, independent of setting values and persistence. */
public final class SettingLayout {
    private final Map<Setting, Setting> partners = new IdentityHashMap<>();
    private boolean pairedRows;

    public void enablePairedRows() {
        pairedRows = true;
    }

    public boolean usesPairedRows() {
        return pairedRows;
    }

    void pair(Setting left, Setting right) {
        if (left == null || right == null || left == right) {
            throw new IllegalArgumentException("A row needs two different controls");
        }
        enablePairedRows();
        partners.put(left, right);
        partners.put(right, left);
    }

    public boolean shareRow(Setting left, Setting right) {
        if (left == null || right == null || left == right || left.isFullWidth() || right.isFullWidth()) return false;
        Setting partner = partners.get(left);
        if (partner != null || partners.containsKey(right)) {
            // Subclasses can override a base declaration. Keep orphaned controls full width.
            return partner == right && partners.get(right) == left;
        }
        return pairedRows && left instanceof BooleanSetting && right instanceof BooleanSetting;
    }
}
