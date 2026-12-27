package vorga.phazeclient.implement.cosmetics;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class CosmeticModelCacheChecks {
    private static int checks;

    public static void main(String[] args) throws Exception {
        Path file = Files.createTempFile("phaze-model-refresh-", ".bbmodel");
        try {
            replacementAndRemoval(file);
            decodedResources(file);
            visibleOutfitChanges(file);
        } finally {
            Files.deleteIfExists(file);
        }
        System.out.println("Cosmetic model cache checks passed: " + checks);
    }

    private static void replacementAndRemoval(Path file) throws Exception {
        var entry = new CosmeticsState.CosmeticEntry("wings", file, "");
        var released = new ArrayList<String>();
        var cache = new CosmeticModelCache<String>(released::add);
        Files.writeString(file, "original");
        var first = CosmeticModelCache.Version.read(entry);
        check(!cache.install(first, "old") && released.isEmpty(), "first installation retires nothing");
        check(cache.version("wings").equals(CosmeticModelCache.Version.read(entry)), "unchanged source skips decoding");
        var otherVariant = new CosmeticsState.CosmeticEntry("wings", file, "variant");
        check(!first.equals(CosmeticModelCache.Version.read(otherVariant)), "model parameters also invalidate the cache");
        Files.writeString(file, "new contents");
        Files.setLastModifiedTime(file, first.modified());
        var second = CosmeticModelCache.Version.read(entry);
        check(!first.equals(second), "changed file length invalidates even an identical modification time");
        cache.fail("wings");
        check(cache.failed("wings") && cache.get("wings").equals("old") && released.isEmpty(),
                "failed reload preserves the previous renderable model");
        cache.fail("missing");
        check(!cache.refresh(id -> true) && !cache.failed("wings") && !cache.failed("missing"),
                "catalog refresh makes both failed cold starts and failed replacements retryable");
        check(cache.install(second, "new") && cache.get("wings").equals("new") && released.equals(List.of("old")),
                "successful replacement retires the old model once");
        check(cache.refresh(id -> false) && cache.get("wings") == null, "removed model disappears on refresh");
        cache.clear();
        check(released.equals(List.of("old", "new")), "full reset cannot release a removed model twice");
    }

    private static void visibleOutfitChanges(Path file) throws Exception {
        var selected = new CosmeticsState.CosmeticEntry("selected", file, "");
        var other = new CosmeticsState.CosmeticEntry("other", file, "");
        var hat = new CosmeticsState.CosmeticEntry("hat", file, "", CosmeticsState.CosmeticType.HAT,
                CosmeticsCatalog.Category.HATS, "", 0);
        var cache = new CosmeticModelCache<Object>(ignored -> { });
        var preview = new CosmeticPreviewOutfit();
        var equipped = Map.of(CosmeticsState.CosmeticType.WING, other.name(),
                CosmeticsState.CosmeticType.HAT, hat.name());
        var first = preview.key(cache, selected, equipped);
        var frame = new CosmeticPreviewFrame();
        frame.captured(first, "paused", 100);
        cache.install(CosmeticModelCache.Version.read(other), new Object());
        check(preview.key(cache, selected, equipped) == first, "the selected model masks its equipped slot");
        cache.install(CosmeticModelCache.Version.read(selected), new Object());
        var uploaded = preview.key(cache, selected, equipped);
        check(frame.needsCapture(uploaded, "paused", 101), "a cold upload appears even during a paused animation");
        cache.install(CosmeticModelCache.Version.read(hat), new Object());
        var dressed = preview.key(cache, selected, equipped);
        check(!dressed.equals(uploaded), "a visible equipped slot can load independently");
        var hidden = preview.key(cache, selected, Map.of());
        check(!hidden.equals(dressed), "hiding equipped items changes the outfit");
        cache.install(CosmeticModelCache.Version.read(hat), new Object());
        check(preview.key(cache, selected, Map.of()) == hidden, "hidden replacement does not invalidate preview");
        cache.refresh(ignored -> false);
        check(!preview.key(cache, selected, Map.of()).equals(hidden), "retired assets leave the preview");
        preview.clear();
        check(preview.key(cache, null, Map.of()).equals(List.of()), "closing releases the outfit snapshot");
        frame.close();
    }

    private static void decodedResources(Path file) throws Exception {
        Files.write(file, Files.readAllBytes(Path.of("src/main/resources/assets/phaze/cosmetics/models/frog.bbmodel")));
        var entry = new CosmeticsState.CosmeticEntry("frog", file, "");
        var cache = new CosmeticModelCache<BlockbenchWingModel>(BlockbenchWingModel::discardDecoded);
        try {
            var version = CosmeticModelCache.Version.read(entry);
            var model = BlockbenchWingModel.load(file, "", CosmeticsState.CosmeticType.PET);
            cache.install(version, model);
            check(cache.get("frog") == model && version.equals(CosmeticModelCache.Version.read(entry)),
                    "a real decoded Blockbench model transfers without changing its file");
        } finally {
            cache.clear();
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }
}
