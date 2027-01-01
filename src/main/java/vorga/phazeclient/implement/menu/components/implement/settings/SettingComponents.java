package vorga.phazeclient.implement.menu.components.implement.settings;

import vorga.phazeclient.api.feature.module.setting.Setting;
import vorga.phazeclient.api.feature.module.setting.implement.*;
import vorga.phazeclient.implement.menu.components.implement.settings.multiselect.MultiSelectComponent;
import vorga.phazeclient.implement.menu.components.implement.settings.select.SelectComponent;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/** Factories are consulted when a screen is built, never during layout or rendering. */
public final class SettingComponents {
    private static final Map<Class<?>, Function<Setting, AbstractSettingComponent>> FACTORIES = new ConcurrentHashMap<>();

    static {
        register(BooleanSetting.class, CheckboxComponent::new);
        register(BindSetting.class, BindComponent::new);
        register(ColorSetting.class, ColorComponent::new);
        register(TextSetting.class, TextComponent::new);
        register(PlayerListSetting.class, PlayerListComponent::new);
        register(ValueSetting.class, ValueComponent::new);
        register(GroupSetting.class, GroupComponent::new);
        register(ButtonSetting.class, SButtonComponent::new);
        register(ItemPickerSetting.class, ItemPickerComponent::new);
        register(SelectSetting.class, SelectComponent::new);
        register(MultiSelectSetting.class, MultiSelectComponent::new);
        register(MultiColorSetting.class, MultiColorComponent::new);
        register(SectionSetting.class, SectionComponent::new);
        register(WaypointListSetting.class, WaypointListComponent::new);
    }

    private SettingComponents() {}

    /** An extension can specialize a subtype without replacing the built-in control for its parent. */
    public static <S extends Setting> Registration register(Class<S> type,
            Function<? super S, ? extends AbstractSettingComponent> factory) {
        Objects.requireNonNull(factory);
        if (type == Setting.class) throw new IllegalArgumentException("Register a concrete setting subtype");
        Function<Setting, AbstractSettingComponent> checked = setting -> factory.apply(type.cast(setting));
        if (FACTORIES.putIfAbsent(type, checked) != null) {
            throw new IllegalStateException("Menu control already registered for " + type.getName());
        }
        return () -> FACTORIES.remove(type, checked);
    }

    public interface Registration extends AutoCloseable {
        @Override
        void close();
    }

    public static void addAll(List<Setting> settings, List<AbstractSettingComponent> components) {
        for (Setting setting : settings) components.add(create(setting));
    }

    public static AbstractSettingComponent create(Setting setting) {
        for (Class<?> type = setting.getClass(); type != Setting.class; type = type.getSuperclass()) {
            var factory = FACTORIES.get(type);
            if (factory == null) continue;
            AbstractSettingComponent component = Objects.requireNonNull(factory.apply(setting));
            if (component.getSetting() != setting) throw new IllegalStateException("Factory bound a different setting");
            return component;
        }
        throw new IllegalArgumentException("Missing menu control for " + setting.getClass().getName());
    }
}
