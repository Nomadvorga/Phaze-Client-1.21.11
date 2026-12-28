package vorga.phazeclient.api.feature.module.setting.implement;

import lombok.Getter;
import vorga.phazeclient.api.feature.module.setting.Setting;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

public class MultiColorSetting extends Setting {
    private final List<ColorSetting> colors;
    @Getter
    private int selectedColorIndex;
    private Integer defaultSelectedColorIndex;

    public MultiColorSetting(String configId, String description) {
        this(configId, configId, description);
    }

    public MultiColorSetting(String configId, String label, String description) {
        super(configId, label, description);
        this.colors = new ArrayList<>();
    }

    public MultiColorSetting colors(String... colorNames) {
        if (getModuleContext() != null) throw new IllegalStateException("Palette already registered");
        var replacement = new ArrayList<ColorSetting>(colorNames.length);
        for (int i = 0; i < colorNames.length; i++) {
            replacement.add(new ColorSetting(colorNames[i], "Color " + (i + 1) + " for " + getRawName()).visible(getVisible()));
        }
        colors.clear();
        colors.addAll(replacement);
        selectedColorIndex = 0;
        defaultSelectedColorIndex = null;
        return this;
    }

    public MultiColorSetting defaultColors(int... defaultColors) {
        for (int i = 0; i < Math.min(colors.size(), defaultColors.length); i++) {
            colors.get(i).setColor(defaultColors[i]);
        }
        return this;
    }

    public MultiColorSetting visible(Supplier<Boolean> visible) {
        setVisible(visible);
        return this;
    }

    @Override
    public void setVisible(Supplier<Boolean> visible) {
        super.setVisible(visible);
        for (ColorSetting color : colors) {
            color.setVisible(visible);
        }
    }

    public ColorSetting getColor1() {
        return !colors.isEmpty() ? colors.getFirst() : null;
    }

    public ColorSetting getColor2() {
        return colors.size() > 1 ? colors.get(1) : null;
    }

    public ColorSetting getColor3() {
        return colors.size() > 2 ? colors.get(2) : null;
    }

    public ColorSetting getColor(int index) {
        if (index >= 0 && index < colors.size()) {
            return colors.get(index);
        }
        return null;
    }

    public int[] getColorValues() {
        return colors.stream().mapToInt(ColorSetting::getColor).toArray();
    }

    public int getColorCount() {
        return colors.size();
    }

    public List<ColorSetting> getColors() {
        return List.copyOf(colors);
    }

    public List<ColorSetting> getAllColors() {
        return new ArrayList<>(colors);
    }

    public void validateIndex(int index) {
        if (index < 0 || index >= Math.max(1, colors.size())) throw new IllegalArgumentException("Invalid palette index");
    }

    public void setSelectedColorIndex(int index) {
        validateIndex(index);
        if (index == selectedColorIndex) return;
        selectedColorIndex = index;
        notifyChange();
    }

    @Override
    public void captureDefault() {
        if (defaultSelectedColorIndex == null) defaultSelectedColorIndex = selectedColorIndex;
        for (ColorSetting color : colors) {
            color.setModuleContext(getModuleContext());
            color.captureDefault();
        }
    }

    @Override
    public boolean isModified() {
        if (defaultSelectedColorIndex != null && selectedColorIndex != defaultSelectedColorIndex) return true;
        for (ColorSetting color : colors) {
            if (color.isModified()) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void reset() {
        if (defaultSelectedColorIndex != null) setSelectedColorIndex(defaultSelectedColorIndex);
        for (ColorSetting color : colors) {
            color.reset();
        }
    }
}
