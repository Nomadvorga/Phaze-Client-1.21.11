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
import vorga.phazeclient.base.QuickImports;
import vorga.phazeclient.base.util.HolyWorldFeatureControlService;
import vorga.phazeclient.base.util.RemoteRulesService;
import vorga.phazeclient.base.util.ServerUtil;
import net.minecraft.client.MinecraftClient;
import org.lwjgl.glfw.GLFW;

import java.util.function.Consumer;

@Getter
@Setter
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
public class Module extends SettingRepository implements QuickImports {
    String name;
    String visibleName;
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
    private static Consumer<Module> globalStateChangeListener;

    public void switchState() {
        setState(!state);
    }

    public void setState(boolean state) {
        if (state && isServerLocked()) {
            return;
        }
        if (state) {
            HolyWorldFeatureControlService.getInstance().requestFeatureStatus(getIdentifier());
        }
        animation.setDirection(state ? Direction.FORWARDS : Direction.BACKWARDS);
        if (state != this.state) {
            this.state = state;
            handleStateChange();
            notifyStateChange();
        }
    }

    private void notifyStateChange() {
        if (batchingState) return;
        if (vorga.phazeclient.api.system.logging.FullLog.isEnabled()) {
            vorga.phazeclient.api.system.logging.FullLogRuntime.moduleChanged(this);
        }
        if (globalStateChangeListener != null) {
            globalStateChangeListener.accept(this);
        }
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
            if (vorga.phazeclient.api.system.logging.FullLog.isEnabled()) {
                vorga.phazeclient.api.system.logging.FullLogRuntime.moduleChanged(this);
            }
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
            syncServerLock();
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
        boolean locked = isServerLocked();
        if (locked == serverSuppressed) {
            return;
        }
        serverSuppressed = locked;
        if (!showEnable || !state) {
            return;
        }
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.player == null || mc.world == null) {
            return;
        }
        if (locked) {
            deactivate();
        } else {
            activate();
        }
    }

    private void handleStateChange() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc != null && mc.player != null && mc.world != null && !serverSuppressed) {
            if (state) {
                activate();
            } else {
                deactivate();
            }
        }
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
        if (RemoteRulesService.getInstance().shouldHideModuleWhenOffline(getIdentifier())) {
            return false;
        }
        return !isServerLocked();
    }

    public void activate() {
    }

    public void deactivate() {
    }

    private static String extractModuleContext(String moduleName) {
        if (moduleName != null && moduleName.startsWith("module.") && moduleName.endsWith(".name")) {
            String withoutPrefix = moduleName.substring(7);
            return withoutPrefix.substring(0, withoutPrefix.length() - 5);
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
        return vorga.phazeclient.base.util.Lang.translate(getDescription());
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
        if (RemoteRulesService.getInstance().shouldHideModuleWhenOffline(getIdentifier())) {
            return true;
        }
        String host = ServerUtil.getCurrentServerHost();
        if (host == null || host.isEmpty()) {
            return false;
        }

        String identifier = getIdentifier();

        if (RemoteRulesService.getInstance().isModuleExplicitlyAllowed(identifier)) {
            return false;
        }

        if (!isServerAllowed()) {
            return true;
        }
        if (!ServerUtil.isModuleAllowedByMirroredRules(identifier)) {
            return true;
        }
        return RemoteRulesService.getInstance().isModuleBlocked(identifier)
                || HolyWorldFeatureControlService.getInstance().isFeatureDisabled(identifier);
    }
}
