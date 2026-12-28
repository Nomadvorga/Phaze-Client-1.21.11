package vorga.phazeclient.api.feature.module.setting.implement;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.Accessors;
import vorga.phazeclient.api.feature.module.setting.Setting;
import java.util.function.Consumer;
import java.util.function.Supplier;
@Getter
@Setter
@Accessors(chain = true)
public class ValueSetting extends Setting {
    private float value, min, max;
    @Setter(AccessLevel.NONE)
    private float serializedValue;
    private final SliderInput input = new SliderInput();
    private Float defaultValue;
    private Consumer<Float> onChangeCallback;
    public ValueSetting(String configId, String description) {
        this(configId, configId, description);
    }

    public ValueSetting(String configId, String label, String description) {
        super(configId, label, description);
    }
    public ValueSetting range(float min, float max) {
        if (!Float.isFinite(min) || !Float.isFinite(max) || min >= max) {
            throw new IllegalArgumentException("Invalid range for " + getConfigId());
        }
        this.min = min;
        this.max = max;
        if (defaultValue == null) {
            value = serializedValue = Math.clamp(value, min, max);
        } else {
            restoreValue(serializedValue);
        }
        return this;
    }
    public ValueSetting range(int min, int max) {
        range((float) min, (float) max);
        input.setInteger(true);
        return this;
    }
    public ValueSetting setMin(float min) {
        return range(min, max);
    }
    public ValueSetting setMax(float max) {
        return range(min, max);
    }
    public ValueSetting step(float step) {
        input.setStep(step);
        return this;
    }
    public ValueSetting snapTo(float target, float radius) {
        input.setSnapTarget(target);
        input.setSnapRadius(Math.abs(radius));
        return this;
    }
    public ValueSetting snapToDefault(float radius) {
        return snapTo(defaultValue != null ? defaultValue : value, radius);
    }
    public float applySnap(float raw) {
        return input.applySnap(raw);
    }

    public ValueSetting onAdjustment(Runnable begin, Runnable end) {
        input.setBeginAdjustment(begin);
        input.setEndAdjustment(end);
        return this;
    }

    // Keep the fluent declaration API for existing modules.
    public boolean isInteger() { return input.isInteger(); }
    public float getStep() { return input.getStep(); }
    public float getSnapTarget() { return input.getSnapTarget(); }
    public float getSnapRadius() { return input.getSnapRadius(); }
    public ValueSetting setInteger(boolean integer) { input.setInteger(integer); return this; }
    public ValueSetting setStep(float step) { return step(step); }
    public ValueSetting setSnapTarget(float target) { input.setSnapTarget(target); return this; }
    public ValueSetting setSnapRadius(float radius) { input.setSnapRadius(radius); return this; }

    public int getInt() {
        return (int) value;
    }
    public ValueSetting visible(Supplier<Boolean> visible) {
        setVisible(visible);
        return this;
    }
    public ValueSetting onChange(Consumer<Float> callback) {
        this.onChangeCallback = callback;
        return this;
    }
    public ValueSetting setValue(float value) {
        float effective = bounded(value);
        if (defaultValue == null) defaultValue = effective;
        update(effective, effective);
        return this;
    }

    /** Preserve wider ranges from other versions until the user edits or resets this setting. */
    public void restoreValue(float stored) {
        float effective = bounded(stored);
        captureDefault();
        update(stored, effective);
    }

    private float bounded(float number) {
        if (!Float.isFinite(number)) throw new IllegalArgumentException("Non-finite value for " + getConfigId());
        // A slider with no declared range is unrestricted. Steps and snapping are input aids only.
        return min < max ? Math.clamp(number, min, max) : number;
    }

    private void update(float stored, float effective) {
        boolean changed = value != effective;
        if (!changed && serializedValue == stored) return;
        value = effective;
        serializedValue = stored;
        notifyChange();
        if (changed && onChangeCallback != null) {
            onChangeCallback.accept(effective);
        }
    }

    @Override
    public void captureDefault() {
        if (defaultValue == null) defaultValue = value;
    }

    @Override
    public boolean isModified() {
        return defaultValue != null && serializedValue != bounded(defaultValue);
    }
    @Override
    public void reset() {
        if (defaultValue != null) {
            setValue(defaultValue);
        }
    }
}
