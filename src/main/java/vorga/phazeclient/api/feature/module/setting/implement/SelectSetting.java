package vorga.phazeclient.api.feature.module.setting.implement;

import lombok.Getter;
import vorga.phazeclient.api.feature.module.setting.Setting;

import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

public class SelectSetting extends Setting {
    @Getter
    private String serializedSelection;
    private String selected;
    private List<String> list;
    private Supplier<List<String>> dynamicValues;
    @Getter
    private Consumer<String> onChangeCallback;
    @Getter
    private String defaultSelected;

    public SelectSetting(String configId, String description) {
        this(configId, configId, description);
    }

    public SelectSetting(String configId, String label, String description) {
        super(configId, label, description);
    }

    public SelectSetting value(String... values) {
        checkUnregistered();
        if (values.length == 0) throw new IllegalArgumentException("Empty choices for " + getConfigId());
        List<String> choices = List.of(values);
        prepareFixedChoices(choices);
        list = choices;
        dynamicValues = null;
        defaultSelected = null;
        selected = serializedSelection = list.getFirst();
        return this;
    }

    /** The supplier can temporarily be empty, e.g. while a resource pack is reloading. */
    public SelectSetting dynamicValues(Supplier<List<String>> values, String fallback) {
        checkUnregistered();
        Objects.requireNonNull(values);
        List<String> defaults = List.of(fallback);
        prepareFixedChoices(List.of());
        dynamicValues = values;
        list = defaults;
        defaultSelected = selected = serializedSelection = fallback;
        return this;
    }

    private void checkUnregistered() {
        if (getModuleContext() != null) throw new IllegalStateException("Choices already registered: " + getConfigId());
    }

    public List<String> getList() {
        if (dynamicValues == null) return list;
        List<String> available = List.copyOf(dynamicValues.get());
        return available.isEmpty() ? list : available;
    }

    public boolean hasDynamicValues() {
        return dynamicValues != null;
    }

    /** Fixed choices are resolved once on write, including those read every HUD frame. */
    public String getSelected() {
        return dynamicValues == null ? selected : resolve(serializedSelection, getList());
    }

    private String resolve(String name, List<String> available) {
        if (name != null && available.contains(name)) return name;
        return defaultSelected != null && available.contains(defaultSelected) ? defaultSelected : available.getFirst();
    }

    public SelectSetting visible(Supplier<Boolean> visible) {
        setVisible(visible);
        return this;
    }

    public SelectSetting selected(String string) {
        if (getModuleContext() != null) {
            setSelected(string);
            return this;
        }
        selected = serializedSelection = resolve(string, getList());
        captureDefault();
        return this;
    }

    @Override
    public void captureDefault() {
        if (defaultSelected == null) defaultSelected = selected;
    }

    /** Subclasses may override the initial choice of an inherited control during construction. */
    public void setDefaultSelected(String name) {
        if (!getList().contains(name)) throw new IllegalArgumentException("Unknown default for " + getConfigId() + ": " + name);
        defaultSelected = name;
    }

    public boolean isSelected(String name) {
        return getSelected().equalsIgnoreCase(name);
    }

    public SelectSetting onChange(Consumer<String> callback) {
        this.onChangeCallback = callback;
        return this;
    }

    public void setSelected(String newSelected) {
        update(newSelected, false);
    }

    /** Keep names from other client builds until a user explicitly selects or resets this field. */
    public void restoreSelection(String value) {
        update(Objects.requireNonNull(value), true);
    }

    private void update(String name, boolean preserveUnavailable) {
        List<String> available = getList();
        String effective = resolve(name, available);
        String stored = preserveUnavailable ? name : effective;
        if (stored.equals(serializedSelection)) return;
        boolean changed = !effective.equals(dynamicValues == null ? selected : resolve(serializedSelection, available));
        serializedSelection = stored;
        selected = effective;
        notifyChange();
        if (changed && onChangeCallback != null) onChangeCallback.accept(effective);
    }

    @Override
    protected List<String> fixedChoices() {
        return hasDynamicValues() || list == null ? List.of() : list;
    }

    public String getSelectedLocalized() {
        return getOptionLabel(getSelected());
    }

    public List<String> getListLocalized() {
        return getList().stream().map(this::getOptionLabel).toList();
    }

    @Override
    public boolean isModified() {
        return defaultSelected != null && !defaultSelected.equals(serializedSelection);
    }

    @Override
    public void reset() {
        if (defaultSelected != null) {
            restoreSelection(defaultSelected);
        }
    }

}
