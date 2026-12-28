package vorga.phazeclient.core;

import net.minecraft.client.MinecraftClient;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.system.logging.FullLog;
import vorga.phazeclient.api.system.logging.FullLogRuntime;
import vorga.phazeclient.base.util.HolyWorldFeatureControlService;
import vorga.phazeclient.base.util.RemoteRulesService;
import vorga.phazeclient.base.util.ServerUtil;

import java.util.function.Predicate;
import java.util.function.Supplier;

/** Evaluate live rules in priority order without capturing a host or a connection snapshot. */
record ClientModulePolicy(Predicate<String> hiddenOffline, Supplier<String> host,
                          Predicate<String> explicitlyAllowed, Predicate<String> mirroredAllowed,
                          Predicate<String> blocked, Predicate<String> featureDisabled) implements Module.Policy {
    static ClientModulePolicy create() {
        RemoteRulesService rules = RemoteRulesService.getInstance();
        return new ClientModulePolicy(rules::shouldHideModuleWhenOffline, ServerUtil::getCurrentServerHost,
                rules::isModuleExplicitlyAllowed, ServerUtil::isModuleAllowedByMirroredRules,
                rules::isModuleBlocked, HolyWorldFeatureControlService.getInstance()::isFeatureDisabled);
    }

    @Override public boolean isServerLocked(Module module) {
        String id = module.getIdentifier();
        if (hiddenOffline.test(id)) return true;
        String current = host.get();
        if (current == null || current.isEmpty() || explicitlyAllowed.test(id)) return false;
        return !module.isServerAllowed() || !mirroredAllowed.test(id) || blocked.test(id) || featureDisabled.test(id);
    }

    @Override public boolean inWorld() {
        MinecraftClient client = MinecraftClient.getInstance();
        return client != null && client.player != null && client.world != null;
    }

    @Override public void requestFeatureStatus(String identifier) {
        HolyWorldFeatureControlService.getInstance().requestFeatureStatus(identifier);
    }

    @Override public void moduleChanged(Module module) {
        if (FullLog.isEnabled()) FullLogRuntime.moduleChanged(module);
    }
}
