package vorga.phazeclient.implement.menu.profile;

import com.google.gson.JsonObject;
import net.minecraft.client.MinecraftClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.core.Main;
import vorga.phazeclient.implement.config.ConfigEffects;
import vorga.phazeclient.implement.config.HudConfig;
import vorga.phazeclient.implement.config.LegacyProfileStorage;
import vorga.phazeclient.implement.config.SettingSerializer;
import vorga.phazeclient.implement.features.modules.hud.BossBarHud;
import vorga.phazeclient.implement.features.modules.hud.RectHudModule;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** Legacy flat .profile files. Their active marker is independent of ConfigManager's .Phaze selection. */
public final class MenuProfileManager {
    private static final Logger LOG = LoggerFactory.getLogger(MenuProfileManager.class);
    private static final class Client {
        private static final MenuProfileManager INSTANCE = new MenuProfileManager(profilesDirectory(),
                () -> Main.getInstance().getModuleProvider().getModules());
    }

    private final LegacyProfileStorage storage;
    private final Supplier<List<Module>> modules;
    private boolean initialized;
    private boolean applying;

    MenuProfileManager(Path directory, Supplier<List<Module>> modules) {
        this.storage = new LegacyProfileStorage(directory);
        this.modules = modules;
    }

    public static MenuProfileManager getInstance() {
        return Client.INSTANCE;
    }

    public synchronized String getActiveProfile() {
        return storage.activeName();
    }

    public synchronized void ensureInitialized() {
        if (initialized || applying) return;
        String initial = storage.scan();
        if (initial == null || storage.names().isEmpty() && !saveProfile(initial)) return;
        initialized = loadProfile(initial);
    }

    public synchronized List<String> getProfiles() {
        ensureInitialized();
        return storage.names();
    }

    public synchronized String createNewProfile() {
        ensureInitialized();
        if (!initialized || applying) return null;
        JsonObject snapshot = snapshot();
        return snapshot == null ? null : storage.createNext(snapshot);
    }

    public synchronized boolean selectProfile(String profileName) {
        ensureInitialized();
        if (applying || profileName == null) return false;
        if (storage.isActive(profileName)) return true;
        // An interrupted or newer startup file must not lock the user out of every other card.
        // Only a successful explicit selection enables subsequent saves.
        if (!applyProfile(profileName, true)) return false;
        initialized = true;
        return true;
    }

    public synchronized boolean renameProfile(String oldName, String newName) {
        ensureInitialized();
        return initialized && !applying && storage.rename(oldName, newName);
    }

    public synchronized boolean deleteProfile(String profileName) {
        ensureInitialized();
        return initialized && !applying && storage.delete(profileName);
    }

    public synchronized void saveCurrentProfile() {
        ensureInitialized();
        if (!initialized || applying) return;
        JsonObject snapshot = snapshot();
        if (snapshot != null && !storage.save(snapshot)) LOG.warn("Could not save profile {}", storage.activeName());
    }

    public synchronized String getDefaultProfileName() {
        return LegacyProfileStorage.DEFAULT;
    }

    private JsonObject snapshot() {
        try {
            return serializeCurrentState(storage.activeName());
        } catch (RuntimeException failure) {
            LOG.error("Could not serialize profile {}", storage.activeName(), failure);
            return null;
        }
    }

    private boolean saveProfile(String name) {
        JsonObject snapshot = snapshot();
        return snapshot != null && storage.create(name, snapshot);
    }

    private boolean loadProfile(String name) {
        return applyProfile(name, false);
    }

    private boolean applyProfile(String name, boolean switching) {
        LegacyProfileStorage.Selection candidate = storage.read(name);
        if (candidate == null) return false;
        Runnable primary = prepareProfile(candidate.name(), candidate.primary());
        boolean recovered = primary == null;
        Runnable apply = recovered ? prepareProfile(candidate.name(), candidate.backup()) : primary;
        if (apply == null) return false;
        JsonObject previous = snapshot();
        Runnable rollback = prepareProfile(storage.activeName(), previous);
        if (rollback == null) return false;
        applying = true;
        try {
            return ConfigEffects.applyAndCommit(apply, rollback,
                    () -> storage.activate(candidate, recovered, switching ? previous : null));
        } catch (RuntimeException failure) {
            LOG.warn("Could not apply profile {}", name, failure);
            return false;
        } finally {
            applying = false;
        }
    }

    private Runnable prepareProfile(String name, JsonObject root) {
        if (root == null) return null;
        try {
            SettingSerializer serializer = SettingSerializer.forDocument(root);
            JsonObject entries = root.has("modules") ? root.getAsJsonObject("modules") : root;
            List<Runnable> changes = new ArrayList<>();
            for (Module module : modules.get()) {
                String id = module.getIdentifier();
                JsonObject data = entries.has(id) ? entries.getAsJsonObject(id) : new JsonObject();
                if (module instanceof BossBarHud) data = BossBarHud.migrateLegacyData(data);
                if (!data.has("enabled")) {
                    data = data.deepCopy();
                    data.addProperty("enabled", false);
                }
                changes.add(serializer.prepareFlat(module, data));
                if (module instanceof RectHudModule hud) changes.add(HudConfig.prepare(hud, data, -1, -1));
            }
            return () -> changes.forEach(Runnable::run);
        } catch (RuntimeException ex) {
            LOG.warn("Invalid profile {}", name, ex);
            return null;
        }
    }

    private JsonObject serializeCurrentState(String profileName) {
        JsonObject root = new JsonObject();
        SettingSerializer.markCurrent(root);
        root.addProperty("profileName", profileName);
        root.addProperty("savedAt", Instant.now().toString());
        JsonObject entries = new JsonObject();
        for (Module module : modules.get()) {
            JsonObject data = SettingSerializer.writeFlat(module);
            if (module instanceof RectHudModule hud) HudConfig.write(hud, data);
            entries.add(module.getIdentifier(), data);
        }
        root.add("modules", entries);
        return root;
    }

    private static Path profilesDirectory() {
        MinecraftClient client = MinecraftClient.getInstance();
        Path root = client != null ? client.runDirectory.toPath() : Path.of(".");
        return root.resolve("Phaze").resolve("configs");
    }
}
