package vorga.phazeclient.implement.menu.profile;

import com.google.gson.JsonObject;
import lombok.Getter;
import net.minecraft.client.MinecraftClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.core.Main;
import vorga.phazeclient.implement.config.HudConfig;
import vorga.phazeclient.implement.config.JsonFiles;
import vorga.phazeclient.implement.config.SettingSerializer;
import vorga.phazeclient.implement.features.modules.hud.BossBarHud;
import vorga.phazeclient.implement.features.modules.hud.RectHudModule;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Legacy flat .profile files. Their active marker is independent of ConfigManager's .Phaze selection. */
public final class MenuProfileManager {
    private static final Logger LOG = LoggerFactory.getLogger(MenuProfileManager.class);
    private static final String DEFAULT_PROFILE_NAME = "DEFAULT";
    private static final MenuProfileManager INSTANCE = new MenuProfileManager();
    private final List<String> profiles = new ArrayList<>();
    private final Path activeProfileFile;
    private boolean initialized;

    @Getter
    private String activeProfile = DEFAULT_PROFILE_NAME;

    private MenuProfileManager() {
        activeProfileFile = profilesDirectory().getParent().resolve("files").resolve("current_config");
    }

    public static MenuProfileManager getInstance() {
        return INSTANCE;
    }

    public synchronized void ensureInitialized() {
        if (initialized || !loadProfilesFromDisk()) return;
        if (Files.exists(activeProfileFile)) {
            try {
                activeProfile = sanitizeProfileName(Files.readString(activeProfileFile));
            } catch (IOException ex) {
                LOG.warn("Could not load {}", activeProfileFile, ex);
            }
        }
        if (profiles.isEmpty() && !saveProfile(DEFAULT_PROFILE_NAME)) return;
        String selected = findExistingProfile(activeProfile);
        activeProfile = selected != null ? selected : profiles.getFirst();
        initialized = loadProfile(activeProfile);
    }

    private boolean saveActiveProfile(String name) {
        Path tmp = activeProfileFile.resolveSibling("current_config.tmp");
        try {
            Files.createDirectories(activeProfileFile.getParent());
            Files.writeString(tmp, name);
            Files.move(tmp, activeProfileFile, StandardCopyOption.REPLACE_EXISTING);
            activeProfile = name;
            return true;
        } catch (IOException ex) {
            LOG.error("Could not save {}", activeProfileFile, ex);
            return false;
        }
    }

    public synchronized List<String> getProfiles() {
        ensureInitialized();
        return List.copyOf(profiles);
    }

    public synchronized String createNewProfile() {
        ensureInitialized();
        if (!initialized) return null;
        String name = nextNewProfileName();
        return saveProfile(name) && saveActiveProfile(name) ? name : null;
    }

    public synchronized boolean selectProfile(String profileName) {
        ensureInitialized();
        String existing = findExistingProfile(profileName);
        if (existing == null || !initialized) return false;
        if (existing.equals(activeProfile)) return true;
        Runnable apply = prepareProfile(existing);
        if (apply == null || !saveProfile(activeProfile) || !saveActiveProfile(existing)) return false;
        apply.run();
        return true;
    }

    public synchronized boolean renameProfile(String oldName, String newName) {
        ensureInitialized();
        String existing = findExistingProfile(oldName);
        String renamed = sanitizeProfileName(newName);
        if (!initialized || existing == null || renamed.isBlank() || findExistingProfile(renamed) != null) return false;
        Path from = profilePath(existing);
        Path to = profilePath(renamed);
        if (!Files.notExists(to)) return false;
        JsonObject root = JsonFiles.readLegacyProfile(from);
        if (root == null) return false;
        root.addProperty("profileName", renamed);
        if (!JsonFiles.writeLegacyProfile(to, root)) return false;
        boolean active = existing.equals(activeProfile);
        if (active && !saveActiveProfile(renamed)) {
            deleteFile(to);
            return false;
        }
        if (!deleteFile(from)) {
            if (!active || saveActiveProfile(existing)) deleteFile(to);
            return false;
        }
        profiles.remove(existing);
        profiles.add(renamed);
        sortProfiles();
        return true;
    }

    public synchronized boolean deleteProfile(String profileName) {
        ensureInitialized();
        String existing = findExistingProfile(profileName);
        if (existing == null || existing.equalsIgnoreCase(DEFAULT_PROFILE_NAME) || existing.equals(activeProfile)) return false;
        if (!deleteFile(profilePath(existing))) return false;
        profiles.remove(existing);
        return true;
    }

    private static boolean deleteFile(Path file) {
        try {
            Files.deleteIfExists(file);
            return true;
        } catch (IOException ex) {
            LOG.error("Could not delete {}", file, ex);
            return false;
        }
    }

    public synchronized void saveCurrentProfile() {
        ensureInitialized();
        if (initialized) saveProfile(activeProfile);
    }

    public synchronized String getDefaultProfileName() {
        return DEFAULT_PROFILE_NAME;
    }

    private boolean loadProfilesFromDisk() {
        profiles.clear();
        try {
            Files.createDirectories(profilesDirectory());
            try (var stream = Files.list(profilesDirectory())) {
                for (Path path : stream.filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".profile")).toList()) {
                    JsonObject root = JsonFiles.read(path);
                    String name = stripExtension(path.getFileName().toString());
                    if (root != null && root.has("profileName") && root.get("profileName").isJsonPrimitive()) {
                        String label = sanitizeProfileName(root.get("profileName").getAsString());
                        if (!label.isBlank() && profilePath(label).equals(path)) name = label;
                    }
                    if (!name.isBlank() && findExistingProfile(name) == null) profiles.add(name);
                }
            }
            sortProfiles();
            return true;
        } catch (IOException ex) {
            LOG.error("Could not list profiles in {}", profilesDirectory(), ex);
            return false;
        }
    }

    private boolean saveProfile(String profileName) {
        String name = sanitizeProfileName(profileName);
        try {
            if (!JsonFiles.writeLegacyProfile(profilePath(name), serializeCurrentState(name))) return false;
            if (findExistingProfile(name) == null) {
                profiles.add(name);
                sortProfiles();
            }
            return true;
        } catch (RuntimeException ex) {
            LOG.error("Could not serialize profile {}", name, ex);
            return false;
        }
    }

    private boolean loadProfile(String profileName) {
        Runnable apply = prepareProfile(profileName);
        if (apply == null) return false;
        apply.run();
        return true;
    }

    private Runnable prepareProfile(String name) {
        JsonObject root = JsonFiles.read(profilePath(name));
        if (root == null) return null;
        try {
            SettingSerializer serializer = SettingSerializer.forDocument(root);
            JsonObject modules = root.has("modules") ? root.getAsJsonObject("modules") : root;
            List<Runnable> changes = new ArrayList<>();
            for (Module module : Main.getInstance().getModuleProvider().getModules()) {
                String id = module.getIdentifier();
                JsonObject data = modules.has(id) ? modules.getAsJsonObject(id) : new JsonObject();
                if (module instanceof BossBarHud) data = BossBarHud.migrateLegacyData(data);
                if (!data.has("enabled")) data.addProperty("enabled", false);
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
        JsonObject modules = new JsonObject();
        for (Module module : Main.getInstance().getModuleProvider().getModules()) {
            JsonObject data = SettingSerializer.writeFlat(module);
            if (module instanceof RectHudModule hud) HudConfig.write(hud, data);
            modules.add(module.getIdentifier(), data);
        }
        root.add("modules", modules);
        return root;
    }

    private Path profilesDirectory() {
        MinecraftClient client = MinecraftClient.getInstance();
        Path root = client != null ? client.runDirectory.toPath() : Path.of(".");
        return root.resolve("Phaze").resolve("configs");
    }

    private Path profilePath(String profileName) {
        return profilesDirectory().resolve(sanitizeFileName(profileName) + ".profile");
    }

    private String nextNewProfileName() {
        int index = 1;
        while (true) {
            String name = "new-profile" + index;
            if (findExistingProfile(name) == null) {
                return name;
            }
            index++;
        }
    }

    private String findExistingProfile(String name) {
        if (name == null) {
            return null;
        }

        for (String profile : profiles) {
            if (profile.equalsIgnoreCase(name)) {
                return profile;
            }
        }
        return null;
    }

    private void sortProfiles() {
        profiles.sort((first, second) -> {
            boolean firstDefault = first.equalsIgnoreCase(DEFAULT_PROFILE_NAME);
            boolean secondDefault = second.equalsIgnoreCase(DEFAULT_PROFILE_NAME);
            if (firstDefault && !secondDefault) {
                return -1;
            }
            if (!firstDefault && secondDefault) {
                return 1;
            }
            return first.compareToIgnoreCase(second);
        });
    }

    private String sanitizeProfileName(String name) {
        if (name == null) {
            return "";
        }

        String sanitized = name.trim()
                .replaceAll("[\\\\/:*?\"<>|]", "-")
                .replaceAll("\\s+", " ");
        if (sanitized.isBlank()) {
            return "";
        }
        return sanitized;
    }

    private String sanitizeFileName(String name) {
        return sanitizeProfileName(name).replace(' ', '_');
    }

    private String stripExtension(String fileName) {
        int dotIndex = fileName.lastIndexOf('.');
        return dotIndex > 0 ? fileName.substring(0, dotIndex) : fileName;
    }
}
