package vorga.phazeclient.api.feature.module.setting.implement;

import lombok.Getter;
import vorga.phazeclient.api.feature.module.setting.Setting;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

@Getter
public class MultiSelectSetting extends Setting {
    private List<String> list = List.of();
    private List<String> selected = List.of();
    private List<String> serializedSelection = List.of();
    private List<String> defaultSelected;

    public MultiSelectSetting(String configId, String description) {
        this(configId, configId, description);
    }

    public MultiSelectSetting(String configId, String label, String description) {
        super(configId, label, description);
    }

    public MultiSelectSetting value(String... settings) {
        setList(List.of(settings));
        return this;
    }

    public void setList(List<String> values) {
        List<String> choices = List.copyOf(values);
        if (getModuleContext() != null) {
            if (list.equals(choices)) return;
            throw new IllegalStateException("Choices already registered: " + getConfigId());
        }
        for (String option : choices) {
            if (option.isEmpty() || option.contains(",")) {
                throw new IllegalArgumentException("Unencodable option in " + getConfigId() + ": " + option);
            }
        }
        prepareFixedChoices(choices);
        list = choices;
        if (defaultSelected != null) defaultSelected = known(defaultSelected);
        update(serializedSelection, known(serializedSelection));
    }

    public MultiSelectSetting selected(String... settings) {
        setSelected(List.of(settings));
        captureDefault();
        return this;
    }

    public void setDefaultSelected(List<String> values) {
        defaultSelected = values == null ? null : known(values);
    }

    private List<String> known(List<String> values) {
        return values.stream().filter(list::contains).distinct().toList();
    }

    /** A chip click changes just this token. Foreign tokens, including duplicates, keep their order. */
    public void toggleOption(String option) {
        int rank = list.indexOf(option);
        if (rank < 0) throw new IllegalArgumentException("Unknown option for " + getConfigId() + ": " + option);
        var next = new ArrayList<>(serializedSelection);
        if (!next.removeIf(option::equals)) {
            // Insert in declaration order without sorting a profile written by another version.
            int index = 0;
            while (index < next.size() && list.indexOf(next.get(index)) < rank) index++;
            next.add(index, option);
        }
        update(List.copyOf(next), known(next));
    }

    /** Explicit replacement, including reset, intentionally drops unavailable choices. */
    public void setSelected(List<String> values) {
        List<String> next = values == null ? List.of() : known(values);
        update(next, next);
    }

    /** Keep options from other versions on disk without enabling features unknown to this client. */
    public void restoreSelection(List<String> values) {
        List<String> stored = values.stream().filter(value -> !value.isEmpty()).toList();
        captureDefault();
        update(stored, known(stored));
    }

    private void update(List<String> stored, List<String> effective) {
        if (stored.equals(serializedSelection) && effective.equals(selected)) return;
        serializedSelection = stored;
        selected = effective;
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
        return list;
    }

    public List<String> getListLocalized() {
        return list.stream().map(this::getOptionLabel).toList();
    }

    public List<String> getSelectedLocalized() {
        return selected.stream().map(this::getOptionLabel).toList();
    }

    @Override
    public boolean isModified() {
        return defaultSelected != null && (serializedSelection.size() != defaultSelected.size()
                || !serializedSelection.containsAll(defaultSelected) || !defaultSelected.containsAll(serializedSelection));
    }

    @Override
    public void reset() {
        if (defaultSelected != null) setSelected(defaultSelected);
    }
}
