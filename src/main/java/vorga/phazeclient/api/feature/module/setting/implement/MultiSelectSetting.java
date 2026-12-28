package vorga.phazeclient.api.feature.module.setting.implement;

import lombok.Getter;
import lombok.Setter;
import vorga.phazeclient.api.feature.module.setting.Setting;

import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;

@Getter
@Setter
public class MultiSelectSetting extends Setting {
    private List<String> list, selected = List.of();
    private List<String> defaultSelected;

    public MultiSelectSetting(String configId, String description) {
        this(configId, configId, description);
    }

    public MultiSelectSetting(String configId, String label, String description) {
        super(configId, label, description);
    }

    public MultiSelectSetting value(String... settings) {
        list = Arrays.asList(settings);
        return this;
    }

    public MultiSelectSetting selected(String... settings) {
        List<String> values = List.of(settings);
        if (defaultSelected == null) defaultSelected = values;
        setSelected(values);
        return this;
    }

    public void setSelected(List<String> values) {
        List<String> next = values == null ? List.of() : List.copyOf(values);
        if (next.equals(selected)) return;
        selected = next;
        notifyChange();
    }

    @Override
    public void captureDefault() {
        if (defaultSelected == null) defaultSelected = selected;
    }

    public MultiSelectSetting visible(Supplier<Boolean> visible) {
        setVisible(visible);
        return this;
    }

    public boolean isSelected(String name) {
        return selected.contains(name);
    }

    @Override
    protected List<String> fixedChoices() {
        return list == null ? List.of() : list;
    }

    public List<String> getListLocalized() {
        return list.stream().map(this::getOptionLabel).toList();
    }

    public List<String> getSelectedLocalized() {
        return selected.stream().map(this::getOptionLabel).toList();
    }

    @Override
    public boolean isModified() {
        return defaultSelected != null && (selected.size() != defaultSelected.size()
                || !selected.containsAll(defaultSelected) || !defaultSelected.containsAll(selected));
    }

    @Override
    public void reset() {
        if (defaultSelected != null) setSelected(defaultSelected);
    }
}
