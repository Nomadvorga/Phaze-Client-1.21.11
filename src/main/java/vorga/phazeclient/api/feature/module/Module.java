package vorga.phazeclient.api.feature.module;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.FieldDefaults;
import lombok.experimental.NonFinal;
import vorga.phazeclient.api.feature.module.setting.SettingRepository;
import vorga.phazeclient.api.system.animation.Animation;
import vorga.phazeclient.api.system.animation.Direction;
import vorga.phazeclient.api.system.animation.implement.DecelerateAnimation;
import vorga.phazeclient.api.system.localization.LocalizationManager;
import org.lwjgl.glfw.GLFW;

import java.util.function.Consumer;

@Getter
@Setter
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
public class Module extends SettingRepository {
    /** Client services are attached only after the complete registry has been validated. */
    public interface Policy {
        boolean isServerLocked(Module module);
        boolean inWorld();
        void requestFeatureStatus(String identifier);
        void moduleChanged(Module module);
    }

    String name;
    String visibleName;
    String descriptionTranslationKey;
    ModuleCategory category;
    @NonFinal ModuleCategory secondaryCategory;
    boolean showEnable;
    boolean canBind;
    Animation animation = new DecelerateAnimation().setMs(150).setValue(1);

    public Module(String name, ModuleCategory category) {
        this(name, name, category, true, false);
    }

    public Module(String name, ModuleCategory category, boolean showEnable) {
        this(name, name, category, showEnable, false);
    }

    public Module(String name, ModuleCategory category, boolean showEnable, boolean canBind) {
        this(name, name, category, showEnable, canBind);
    }

    public Module(String name, String visibleName, ModuleCategory category) {
        this(name, visibleName, category, true, false);
    }

    public Module(String name, String visibleName, ModuleCategory category, boolean showEnable) {
        this(name, visibleName, category, showEnable, false);
    }

    public Module(String name, String visibleName, ModuleCategory category, boolean showEnable, boolean canBind) {
        super(extractModuleContext(name));
        this.name = name;
        this.visibleName = visibleName;
        this.descriptionTranslationKey = "setting.description." + settingOwner();
        this.category = category;
        this.secondaryCategory = null;
        this.showEnable = showEnable;
        this.canBind = canBind;
        if (category == ModuleCategory.HUD) settingLayout().enablePairedRows();
    }

    @NonFinal
    int key = GLFW.GLFW_KEY_UNKNOWN, type = 1;

    @NonFinal
    public boolean state;

    @NonFinal
    public boolean expanded = false;

    @NonFinal
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    boolean serverSuppressed;

    @NonFinal
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    boolean batchingState;

    @Setter
    private static volatile Consumer<Module> globalStateChangeListener;

    @NonFinal
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    Policy policy;

    final boolean hasPolicy() {
        return policy != null;
    }

    final void bindPolicy(Policy policy) {
        this.policy = policy;
    }

    public void switchState() {
        setState(!state);
    }

    public void setState(boolean state) {
        if (state && isServerLocked()) {
            return;
        }
        if (state && policy != null) policy.requestFeatureStatus(getIdentifier());
        animation.setDirection(state ? Direction.FORWARDS : Direction.BACKWARDS);
        if (state != this.state) {
            this.state = state;
            // An enable may arrive after a lock was lifted but before the next sync tick.
            if (state) serverSuppressed = false;
            if (!serverSuppressed) runLifecycle(state);
            notifyStateChange();
        }
    }

    private void notifyStateChange() {
        if (batchingState) return;
        if (policy != null) policy.moduleChanged(this);
        Consumer<Module> listener = globalStateChangeListener;
        if (listener != null) listener.accept(this);
    }

    /** Keep normal activation callbacks but publish only the final enabled flag and key. */
    public final void batchStateChanges(Runnable changes) {
        if (batchingState) {
            changes.run();
            return;
        }
        boolean before = state;
        int beforeKey = key;
        batchingState = true;
        try {
            changes.run();
        } finally {
            batchingState = false;
        }
        if (before != state || beforeKey != key) notifyStateChange();
    }

    public void setKey(int key) {
        if (this.key != key) {
            this.key = key;
            notifyStateChange();
        }
    }

    public void setStateSilent(boolean state) {
        if (state && isServerLocked()) {
            return;
        }
        animation.setDirection(state ? Direction.FORWARDS : Direction.BACKWARDS);
        if (state != this.state) {
            this.state = state;
            if (state) serverSuppressed = false;
            if (policy != null) policy.moduleChanged(this);
        }
    }

    public void restoreState(boolean state) {
        restoreState(state, false);
    }

    public void restoreStateSilent(boolean state) {
        restoreState(state, true);
    }

    private void restoreState(boolean state, boolean silent) {
        if (state && isServerLocked()) {
            syncServerLock(true);
            this.state = true;
            return;
        }
        if (silent) {
            setStateSilent(state);
        } else {
            setState(state);
        }
    }

    public void syncServerLock() {
        syncServerLock(isServerLocked());
    }

    private void syncServerLock(boolean locked) {
        if (locked == serverSuppressed) {
            return;
        }
        serverSuppressed = locked;
        if (showEnable && state) runLifecycle(!locked);
    }

    private void runLifecycle(boolean active) {
        if (policy == null || !policy.inWorld()) return;
        if (active) activate();
        else deactivate();
    }

    public boolean isEnabled() {
        return (!showEnable || state) && !isServerLocked();
    }

    public boolean isDefaultStateOn() {
        return false;
    }

    public boolean isEnabledByDefault() {
        return isDefaultStateOn();
    }

    public boolean isVisible() {
        return !isServerLocked();
    }

    public void activate() {
    }

    public void deactivate() {
    }

    private static String extractModuleContext(String moduleName) {
        String prefix = "module.", suffix = ".name";
        if (moduleName != null && moduleName.startsWith(prefix) && moduleName.endsWith(suffix)) {
            int end = moduleName.length() - suffix.length();
            return end <= prefix.length() ? "" : moduleName.substring(prefix.length(), end);
        }
        return moduleName;
    }

    public String getVisibleName() {
        return visibleName;
    }

    @Deprecated
    public String getLocalizedName() {
        return getVisibleName();
    }

    public String getDisplayDescription() {
        return LocalizationManager.getInstance().getOrDefault(descriptionTranslationKey, getDescription());
    }

    public String getDescription() {
        return "No description";
    }

    public String getIcon() {
        return null;
    }

    public float getIconSize() {
        return 16.0F;
    }

    public float getIconOffsetY() {
        return 0.0F;
    }

    public boolean showIconInSettings() {
        return true;
    }

    public String getVisibleNameKey() {
        return visibleName;
    }

    public String getIdentifier() {
        return settingOwner();
    }

    public boolean isServerAllowed() {
        return true;
    }

    public boolean isServerLocked() {
        return policy != null && policy.isServerLocked(this);
    }
}
