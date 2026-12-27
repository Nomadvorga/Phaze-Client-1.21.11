package vorga.phazeclient.implement.cosmetics;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.Util;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.implement.config.JsonFiles;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

public final class CosmeticsState {
    public static final String NONE = "None";

    @Deprecated public static final String WIMGS = "wimgs";
    @Deprecated public static final String FLUFFY_WINGS = "fluffy_wings";
    @Deprecated public static final String GOLDFISH_PET = "goldfish_pet";
    @Deprecated public static final String BIRB_COMPANION = "birb";
    @Deprecated public static final String TURTLE_HAT = "turtle_hat";

    public static final String DEFAULT_WING = "amber_monarch_wings";
    private static final Logger LOG = LoggerFactory.getLogger(CosmeticsState.class);
    private static final long FILE_EXISTS_RECHECK_MS = 1_000L;

    private static final CosmeticsState INSTANCE = new CosmeticsState();

    private final SettingsFile settings = new SettingsFile();
    private String selectedWing = DEFAULT_WING;
    private String selectedCape = NONE;
    private String selectedHat = NONE;
    private final java.util.EnumMap<CosmeticType, String> limbSelections = new java.util.EnumMap<>(CosmeticType.class);
    private final java.util.EnumSet<CosmeticType> equippedLimbs = java.util.EnumSet.noneOf(CosmeticType.class);
    private java.util.Map<CosmeticType, String> outfit;
    private boolean wingEquipped = true;
    private boolean capeEquipped;
    private boolean hatEquipped;
    private float petFollowIntensity = 0.75F;
    private List<CosmeticEntry> catalog = List.of();
    private volatile java.util.Map<String, Path> capeFiles = java.util.Map.of();
    private volatile java.util.Map<String, CosmeticEntry> fastLookup = java.util.Map.of();
    private final java.util.Map<Path, Boolean> fileExists = new java.util.HashMap<>();
    private long fileExistsCheckedMs = Long.MIN_VALUE / 2;

    private CosmeticsState() {
        installBundledModels();
        refreshCatalog();
        load();
    }

    public static CosmeticsState getInstance() {
        return INSTANCE;
    }

    public synchronized String getSelected() {
        return selectedWing;
    }

    public synchronized void setSelected(String selected) {
        if (selected == null || selected.isBlank()) return;
        if (NONE.equalsIgnoreCase(selected)) {
            setSelectedWing(NONE);
            return;
        }
        CosmeticEntry entry = resolveEntry(selected);
        if (entry == null) return;
        if (entry.type() == CosmeticType.WING) {
            setSelectedWing(entry.name());
        } else if (entry.type() == CosmeticType.HAT) {
            setSelectedHat(entry.name());
        } else {
            if (entry.name().equals(limbSelections.put(entry.type(), entry.name()))) return;
            outfit = null;
            save();
            if (equippedLimbs.contains(entry.type())) CosmeticsSyncService.getInstance().publishLocalState();
        }
    }

    public synchronized void setSelectedHat(String selected) {
        if (selected == null || selected.isBlank()) return;
        String canonical = NONE;
        if (!NONE.equalsIgnoreCase(selected)) {
            CosmeticEntry entry = resolveEntry(selected);
            if (entry == null || entry.type() != CosmeticType.HAT) return;
            canonical = entry.name();
        }
        if (selectedHat.equalsIgnoreCase(canonical)) return;
        selectedHat = canonical;
        if (NONE.equalsIgnoreCase(selectedHat)) hatEquipped = false;
        outfit = null;
        save();
        CosmeticsSyncService.getInstance().publishLocalState();
    }

    private void setSelectedWing(String selected) {
        if (selectedWing.equalsIgnoreCase(selected)) return;
        selectedWing = selected;
        outfit = null;
        save();
        CosmeticsSyncService.getInstance().publishLocalState();
    }

    public synchronized boolean isEquipped() {
        return isWingEquipped() || isHatEquipped() || !equippedLimbs.isEmpty();
    }

    public synchronized void setEquipped(boolean equipped) {
        setEquipped(selectedWing, equipped);
    }

    public synchronized String getSelectedWing() {
        return selectedWing;
    }

    @Deprecated
    public synchronized String getSelectedCape() {
        return NONE;
    }

    public synchronized String getSelectedHat() {
        return selectedHat;
    }

    public synchronized String equippedSelection(CosmeticType type) {
        if (type == CosmeticType.WING) return isWingEquipped() ? selectedWing : null;
        if (type == CosmeticType.HAT) return isHatEquipped() ? selectedHat : null;
        return equippedLimbs.contains(type) ? limbSelections.get(type) : null;
    }

    /** Stable identity until a selection changes, including when writing settings fails. */
    synchronized java.util.Map<CosmeticType, String> outfit() {
        if (outfit == null) {
            var copy = new java.util.EnumMap<CosmeticType, String>(CosmeticType.class);
            for (CosmeticType slot : CosmeticType.values()) {
                String id = equippedSelection(slot);
                if (id != null) copy.put(slot, id);
            }
            outfit = java.util.Map.copyOf(copy);
        }
        return outfit;
    }

    public synchronized String getSelectedPet() {
        return limbSelections.getOrDefault(CosmeticType.PET, NONE);
    }

    public synchronized boolean isWingEquipped() {
        return wingEquipped && !NONE.equalsIgnoreCase(selectedWing);
    }

    @Deprecated
    public synchronized boolean isCapeEquipped() {
        return false;
    }

    public synchronized boolean isHatEquipped() {
        return hatEquipped && !NONE.equalsIgnoreCase(selectedHat);
    }

    public synchronized boolean isPetEquipped() {
        return equippedLimbs.contains(CosmeticType.PET);
    }

    public synchronized boolean isEquipped(String cosmetic) {
        if (cosmetic == null) return false;
        CosmeticEntry entry = resolveEntry(cosmetic);
        if (entry == null) return false;
        String selected = equippedSelection(entry.type());
        return selected != null && selected.equalsIgnoreCase(entry.name());
    }

    public synchronized void setEquipped(String cosmetic, boolean equipped) {
        if (cosmetic == null || NONE.equalsIgnoreCase(cosmetic)) return;
        CosmeticEntry entry = resolveEntry(cosmetic);
        if (entry == null) return;
        if (entry.type() == CosmeticType.WING) {
            if (wingEquipped == equipped) return;
            wingEquipped = equipped;
        } else if (entry.type() == CosmeticType.HAT) {
            if (hatEquipped == equipped) return;
            hatEquipped = equipped;
        } else {
            if (entry.name().equals(limbSelections.get(entry.type())) && equippedLimbs.contains(entry.type()) == equipped) return;
            limbSelections.put(entry.type(), entry.name());
            if (equipped) equippedLimbs.add(entry.type());
            else equippedLimbs.remove(entry.type());
        }
        outfit = null;
        save();
        CosmeticsSyncService.getInstance().publishLocalState();
    }

    public synchronized float getPetFollowIntensity() {
        return petFollowIntensity;
    }

    public synchronized void setPetFollowIntensity(float intensity) {
        if (!Float.isFinite(intensity)) return;
        float bounded = Math.max(0.0F, Math.min(1.0F, intensity));
        if (bounded == petFollowIntensity) return;
        petFollowIntensity = bounded;
        save();
    }

    public boolean isAvailable(String cosmetic) {
        return cosmetic != null && fastLookup.containsKey(cosmetic.toLowerCase(Locale.ROOT));
    }

    public synchronized List<CosmeticEntry> getCatalog() {
        return catalog;
    }

    public synchronized void refreshCatalog() {
        List<CosmeticEntry> entries = new ArrayList<>();
        Path directory = cosmeticsDirectory();
        try {
            Files.createDirectories(directory);
            for (CosmeticsCatalog.Definition definition : CosmeticsCatalog.entries()) {
                Path model = directory.resolve(definition.fileName());
                if (Files.isRegularFile(model)) {
                    entries.add(new CosmeticEntry(
                            definition.id(), model, "", definition.type(),
                            definition.category(), definition.attachmentGroup(),
                            definition.attachmentDepthAdjustment()
                    ));
                }
            }
        } catch (IOException | SecurityException failure) {
            LOG.warn("Could not refresh cosmetic models in {}. Keeping the previous catalog", directory, failure);
            return;
        }
        entries.sort(Comparator.comparing(CosmeticEntry::category)
                .thenComparing(CosmeticEntry::name, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(CosmeticEntry::name));
        catalog = List.copyOf(entries);
        java.util.Map<String, CosmeticEntry> lookup = new java.util.HashMap<>(entries.size() * 2);
        for (CosmeticEntry entry : entries) {
            lookup.put(entry.name().toLowerCase(Locale.ROOT), entry);
        }
        fastLookup = java.util.Map.copyOf(lookup);
        java.util.Map<String, Path> capes = new java.util.TreeMap<>();
        try (var files = Files.list(directory)) {
            files.sorted().forEach(file -> {
                String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
                if ((!name.endsWith(".png") && !name.endsWith(".gif")) || !Files.isRegularFile(file)) return;
                Path path = file.toAbsolutePath().normalize();
                capes.put(name, path);
                capes.putIfAbsent(name.substring(0, name.length() - 4), path);
            });
        } catch (IOException | UncheckedIOException | SecurityException failure) {
            LOG.warn("Could not scan capes in {}. Keeping previously discovered capes", directory, failure);
            capes.clear();
            capes.putAll(capeFiles);
        }
        capes.keySet().removeAll(lookup.keySet());
        capes.remove(NONE.toLowerCase(Locale.ROOT));
        capeFiles = java.util.Map.copyOf(capes);
        fileExists.clear();
        fileExistsCheckedMs = Long.MIN_VALUE / 2;
    }

    public synchronized Path resolveModelPath(String cosmetic) {
        CosmeticEntry entry = resolveEntry(cosmetic);
        return entry == null ? null : entry.file();
    }

    public synchronized CosmeticEntry resolveEntry(String cosmetic) {
        CosmeticEntry entry = catalogEntry(cosmetic);
        return entry != null && fileExists(entry.file()) ? entry : null;
    }

    private boolean fileExists(Path file) {
        long now = Util.getMeasuringTimeMs();
        if (now - fileExistsCheckedMs >= FILE_EXISTS_RECHECK_MS) {
            fileExists.clear();
            fileExistsCheckedMs = now;
        }
        return fileExists.computeIfAbsent(file, Files::isRegularFile);
    }

    public Path cosmeticsDirectory() {
        MinecraftClient client = MinecraftClient.getInstance();
        Path runDirectory = client != null && client.runDirectory != null
                ? client.runDirectory.toPath()
                : Path.of(".");
        return runDirectory.resolve("Phaze").resolve("cosmetics");
    }

    private void installBundledModels() {
        Path directory = cosmeticsDirectory();
        try {
            Files.createDirectories(directory);
        } catch (IOException | SecurityException failure) {
            LOG.warn("Unable to prepare cosmetic models in {}", directory, failure);
            return;
        }
        JsonObject previousHashes = previousBundleHashes();
        for (CosmeticsCatalog.Definition definition : CosmeticsCatalog.entries()) {
            Path target = directory.resolve(definition.fileName());
            String resource = "/assets/phaze/cosmetics/models/" + definition.fileName();
            try {
                if (!Files.notExists(target) && !isPreviousBundle(target, previousHashes)) continue;
                try (InputStream input = CosmeticsState.class.getResourceAsStream(resource)) {
                    if (input == null) {
                        LOG.warn("Missing bundled cosmetic model {}", resource);
                        continue;
                    }
                    BundledModel.install(input, target);
                }
            } catch (IOException | SecurityException | NoSuchAlgorithmException failure) {
                LOG.warn("Could not install bundled cosmetic model {}", target, failure);
            }
        }
    }

    private static JsonObject previousBundleHashes() {
        try (InputStream input = CosmeticsState.class.getResourceAsStream("/assets/phaze/cosmetics/models/previous-bundled-hashes.json")) {
            if (input != null) return JsonParser.parseString(new String(input.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
            LOG.debug("No migration list for bundled cosmetic models");
        } catch (IOException | JsonParseException | IllegalStateException | SecurityException failure) {
            LOG.warn("Could not read bundled cosmetic model hashes. Existing files will be preserved", failure);
        }
        return new JsonObject();
    }

    private static boolean isPreviousBundle(Path target, JsonObject previousHashes) throws IOException, NoSuchAlgorithmException {
        var hashes = previousHashes.get(target.getFileName().toString());
        if (hashes == null || !hashes.isJsonArray() || !Files.isRegularFile(target)) return false;
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(target)));
        for (var previous : hashes.getAsJsonArray()) {
            if (previous.isJsonPrimitive() && hash.equals(previous.getAsString())) return true;
        }
        return false;
    }

    static final class BundledModel {
        // A failed extraction must not leave a truncated file that looks like a custom model on restart.
        static void install(InputStream input, Path target) throws IOException {
            Path temporary = Files.createTempFile(target.getParent(), "model-", ".tmp");
            try {
                Files.copy(input, temporary, StandardCopyOption.REPLACE_EXISTING);
                try {
                    Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException unsupported) {
                    Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temporary);
            }
        }
    }

    static final class SettingsFile {
        private static final Logger LOGGER = LoggerFactory.getLogger(SettingsFile.class);
        private boolean writable = true;

        JsonObject read(Path file) {
            JsonObject primary = JsonFiles.read(file);
            if (primary != null) return primary;
            JsonObject backup = JsonFiles.read(file.resolveSibling(file.getFileName() + ".bak"));
            if (backup != null) LOGGER.warn("Restoring cosmetic settings from backup for {}", file);
            else if (!Files.notExists(file)) {
                writable = false;
                LOGGER.warn("Keeping unreadable cosmetic settings intact at {}. Changes will only apply to this session", file);
            }
            return backup;
        }

        boolean write(Path file, JsonObject object) {
            // Keep the known good backup after recovering a missing or malformed primary.
            return writable && JsonFiles.write(file, object, JsonFiles.read(file) != null);
        }
    }

    private synchronized void load() {
        JsonObject object = settings.read(cosmeticsDirectory().resolve("settings.json"));
        if (object == null) return;
        if (object.has("selectedWing") || object.has("selectedCape")
                || object.has("selectedHat") || object.has("selectedPet")) {
            String storedWing = stringValue(object, "selectedWing", DEFAULT_WING);
            selectedWing = NONE.equalsIgnoreCase(storedWing) ? NONE
                    : validSelection(storedWing, CosmeticType.WING) ? canonicalId(storedWing) : DEFAULT_WING;
            selectedHat = validSelection(stringValue(object, "selectedHat", NONE), CosmeticType.HAT)
                    ? canonicalId(stringValue(object, "selectedHat", NONE)) : NONE;
            wingEquipped = booleanValue(object, "wingEquipped", true);
            hatEquipped = validSelection(stringValue(object, "selectedHat", NONE), CosmeticType.HAT)
                    && booleanValue(object, "hatEquipped", false);
        } else {
            String legacy = stringValue(object, "selected", DEFAULT_WING);
            boolean equipped = booleanValue(object, "equipped", true);
            CosmeticEntry legacyEntry = resolveEntry(legacy);
            if (NONE.equalsIgnoreCase(legacy)) {
                selectedWing = NONE;
                wingEquipped = false;
            } else if (legacyEntry != null && legacyEntry.type() == CosmeticType.HAT) {
                selectedHat = legacyEntry.name();
                hatEquipped = equipped;
                wingEquipped = false;
            } else if (legacyEntry != null && legacyEntry.type() == CosmeticType.WING) {
                selectedWing = legacyEntry.name();
                wingEquipped = equipped;
            } else {
                selectedWing = DEFAULT_WING;
                wingEquipped = equipped;
            }
        }

        selectedCape = NONE;
        PetProfile.migrate(object);
        for (CosmeticType type : CosmeticType.values()) {
            if (type == CosmeticType.WING || type == CosmeticType.HAT) continue;
            String key = type.name().toLowerCase(Locale.ROOT);
            String selection = stringValue(object, "selected_" + key, NONE);
            if (validSelection(selection, type)) {
                limbSelections.put(type, canonicalId(selection));
                if (booleanValue(object, "equipped_" + key, false)) equippedLimbs.add(type);
            }
        }
        capeEquipped = false;
        petFollowIntensity = Math.max(0.0F, Math.min(1.0F,
                floatValue(object, "petFollowIntensity", 0.75F)));
    }

    static final class PetProfile {
        static void migrate(JsonObject profile) {
            if (profile.has("selected_pet") || !profile.has("selectedPet")) return;
            profile.add("selected_pet", profile.get("selectedPet"));
            if (!profile.has("equipped_pet")) {
                profile.add("equipped_pet", profile.get("petEquipped"));
            }
        }
    }

    private boolean validSelection(String id, CosmeticType type) {
        if (id == null || id.isBlank() || NONE.equalsIgnoreCase(id)) return false;
        CosmeticEntry entry = resolveEntry(id);
        return entry != null && entry.type() == type;
    }

    private String canonicalId(String id) {
        CosmeticEntry entry = resolveEntry(id);
        return entry == null ? id : entry.name();
    }

    private static String stringValue(JsonObject object, String key, String fallback) {
        var value = object.get(key);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : fallback;
    }

    private static boolean booleanValue(JsonObject object, String key, boolean fallback) {
        String value = stringValue(object, key, null);
        if ("true".equalsIgnoreCase(value)) return true;
        if ("false".equalsIgnoreCase(value)) return false;
        return fallback;
    }

    private static float floatValue(JsonObject object, String key, float fallback) {
        var value = object.get(key);
        if (value == null || !value.isJsonPrimitive()) return fallback;
        try {
            float number = value.getAsFloat();
            if (Float.isFinite(number)) return number;
        } catch (NumberFormatException malformed) {
            LOG.debug("Expected a number in cosmetic setting {}", key, malformed);
        }
        return fallback;
    }

    private synchronized void save() {
        JsonObject object = new JsonObject();
        object.addProperty("selectedWing", selectedWing);
        object.addProperty("selectedCape", NONE);
        object.addProperty("selectedHat", selectedHat);
        object.addProperty("selectedPet", getSelectedPet());
        for (CosmeticType type : limbSelections.keySet()) {
            String key = type.name().toLowerCase(Locale.ROOT);
            object.addProperty("selected_" + key, limbSelections.get(type));
            object.addProperty("equipped_" + key, equippedLimbs.contains(type));
        }
        object.addProperty("wingEquipped", wingEquipped);
        object.addProperty("capeEquipped", false);
        object.addProperty("hatEquipped", hatEquipped);
        object.addProperty("petEquipped", isPetEquipped());
        object.addProperty("petFollowIntensity", petFollowIntensity);
        settings.write(cosmeticsDirectory().resolve("settings.json"), object);
    }

    CosmeticEntry catalogEntry(String selection) {
        return selection == null ? null : fastLookup.get(selection.toLowerCase(Locale.ROOT));
    }

    Path capeFile(String selection) {
        return selection == null ? null : capeFiles.get(selection.toLowerCase(Locale.ROOT));
    }

    public List<String> capeSelections() {
        return capeFiles.keySet().stream().filter(name -> name.endsWith(".png") || name.endsWith(".gif"))
                .sorted().toList();
    }

    public static boolean isCape(String cosmetic) {
        return getInstance().capeFile(cosmetic) != null;
    }

    public static boolean isWing(String cosmetic) {
        return typeOf(cosmetic) == CosmeticType.WING;
    }

    public static boolean isHat(String cosmetic) {
        return typeOf(cosmetic) == CosmeticType.HAT;
    }

    public static boolean isPet(String cosmetic) {
        return typeOf(cosmetic) == CosmeticType.PET;
    }

    public static CosmeticType typeOf(String cosmetic) {
        CosmeticsState state = INSTANCE;
        CosmeticEntry entry = state == null ? null : state.resolveEntry(cosmetic);
        return entry == null ? CosmeticType.WING : entry.type();
    }

    public static String displayNameFor(String cosmetic) {
        if (cosmetic == null) return "";
        String id = cosmetic.toLowerCase(Locale.ROOT);
        String key = "cosmetics.name." + id;
        String localized = Lang.t(key);
        return localized != null && !localized.equals(key) ? localized : titleCaseId(id);
    }

    private static String titleCaseId(String id) {
        String[] parts = id.replace('-', '_').split("_+");
        StringBuilder title = new StringBuilder(id.length());
        for (String part : parts) {
            if (part.isEmpty()) continue;
            if (title.length() > 0) title.append(' ');
            title.append(Character.toUpperCase(part.charAt(0)));
            if (part.length() > 1) title.append(part.substring(1));
        }
        return title.toString();
    }

    public record CosmeticEntry(
            String name,
            Path file,
            String textureVariant,
            CosmeticType type,
            CosmeticsCatalog.Category category,
            String attachmentGroup,
            float attachmentDepthAdjustment
    ) {
        public CosmeticEntry(String name, Path file, String textureVariant) {
            this(name, file, textureVariant, CosmeticType.WING, CosmeticsCatalog.Category.WINGS, "", 0.0F);
        }
    }

    public enum CosmeticType {
        WING,
        HAT,
        GLOVES,
        HAND_EFFECT,
        BOOTS,
        HALO,
        BACK,
        PET,
        TAIL,
        TRAIL,
        NECK,
        AURA,
        JACKET
    }

}
