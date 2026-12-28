package vorga.phazeclient.implement.cosmetics;

import net.minecraft.client.texture.NativeImage;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

public final class CosmeticsLifecycleChecks {
    private static final String ROOT = "vorga/phazeclient/implement/";
    private static int checks;

    public static void main(String[] args) throws Exception {
        wiringAndRetirement();
        decodedOwnership();
        physicalTrailAtlas();
        companionClock();
        System.out.println("Cosmetics lifecycle checks passed: " + checks);
    }

    private static void companionClock() {
        CompanionClock clock = new CompanionClock();
        check(clock.advance(0, false) == 0 && clock.advance(250_000_000L, false) == .1,
                "first frame snaps, interpolation is bounded even from a zero epoch");
        check(clock.seconds() == .25, "trails age by the real running interval");
        check(clock.advance(300_000_000L, true) == 0 && clock.advance(10_000_000_000L, false) == 0
                && clock.seconds() == .25, "paused time cannot age companions on resume");
        check(clock.advance(10_050_000_000L, false) == .05, "resume starts a new interval");
        clock.reset();
        check(clock.advance(20_000_000_000L, false) == 0 && clock.seconds() == 0,
                "world or owner changes reset age and previous timestamp");
    }

    private static void physicalTrailAtlas() {
        try (var first = new NativeImage(2, 1, false); var last = new NativeImage(1, 2, false)) {
            first.fillRect(0, 0, 2, 1, 0xff123456);
            last.fillRect(0, 0, 1, 2, 0xffabcdef);
            var textures = List.of(new BlockbenchWingModel.Texture(0, "first", 16, 16, first, false, true),
                    new BlockbenchWingModel.Texture(1, "last", 8, 8, last, true, true));
            float[] quad = new float[BlockbenchGeometry.BAKED_QUAD_STRIDE];
            quad[3] = quad[4] = 1.0F;
            var batch = new BlockbenchWingModel.GeometryBatch(List.of(), 0, quad);
            var atlas = BlockbenchGeometry.trailAtlas(textures, List.of(List.of(batch), List.of(batch)));
            try (var image = atlas.texture().image) {
                check(image.getWidth() == 3 && image.getHeight() == 2, "trail atlas uses physical PNG dimensions");
                check(image.getColorArgb(1, 0) == 0xff123456 && image.getColorArgb(2, 1) == 0xffabcdef
                        && image.getColorArgb(1, 1) == 0, "physical texture endpoints and transparent padding");
                float[] left = atlas.batches().getFirst().vertices();
                float[] right = atlas.batches().getLast().vertices();
                check(left[3] == 2f / 3f && left[4] == 0.5f && right[3] == 1 && right[4] == 1
                        && right[8] == 2f / 3f, "normalized UVs mapped to physical atlas rectangles");
                check(quad[3] == 1 && quad[4] == 1 && quad[8] == 0 && atlas.batches().getLast().emissive(),
                        "atlas leaves input untouched and retains emissive layers");
            }
        }
        check(new BlockbenchGeometry.Transform("id", "Head_ATTACHMENT", 0, 0, 0, 0, 0, 0, 0).attachment(),
                "mixed-case mount names match the lowercase marker lookup");
    }

    private static void wiringAndRetirement() throws Exception {
        ClassNode renderer = readClass(ROOT + "cosmetics/CosmeticsRenderer");
        MethodNode disconnect = method(renderer, "releaseWorld");
        for (String name : List.of("contextWorld", "companionWorld", "companionOwner")) {
            check(clearsReference(disconnect, name), "disconnect releases " + name);
        }
        check(calls(disconnect).contains("endWorldFrame") && !calls(disconnect).contains("shutdownNow"),
                "world switches end active draws and keep workers available for the next world");
        check(calls(method(renderer, "releaseRenderBuffers")).containsAll(List.of("discard", "shutdownNow", "clear")),
                "resource owner can retire decoded data, GPU caches and prewarm workers");
        check(!calls(method(renderer, "<clinit>")).contains("register"),
                "cosmetic renderer has no independent shutdown registration");
        for (String name : List.of("thumbnailModel", "capePreviewTextureIfReady")) {
            List<String> calls = calls(method(renderer, name));
            check(!calls.contains("registerTextures") && !calls.contains("registerCapeFrames")
                            && !calls.contains("takeReady"),
                    "preview lookups cannot bypass the shared upload budget: " + name);
        }
        check(calls(method(renderer, "uploadPrewarmed")).contains("takeReady"), "one shared model/cape handoff");
        check(calls(method(renderer, "discardPrewarmed")).contains("discard"), "page cleanup owns late results");
        List<String> worldModel = calls(method(renderer, "model"));
        check(worldModel.contains("requestModel") && worldModel.stream().noneMatch(name ->
                        name.equals("load") || name.equals("registerTextures") || name.equals("isRegularFile")
                                || name.equals("readAttributes") || name.equals("getLastModifiedTime")),
                "world render only requests missing models, without synchronous model IO or upload");
        check(calls(method(renderer, "beginWorldFrame")).contains("uploadPrewarmed"),
                "world can upload ready models without opening the catalog");
        List<String> prepare = calls(method(renderer, "prepareModel"));
        var callers = renderer.methods.stream().filter(candidate -> calls(candidate).contains("prepareModel")).toList();
        check(prepare.contains("load") && !prepare.contains("registerTextures")
                        && callers.size() == 1 && callers.getFirst().name.startsWith("lambda$requestModel$"),
                "only the prewarm worker decodes world models");
        ClassNode model = readClass(ROOT + "cosmetics/BlockbenchWingModel");
        check(calls(method(model, "close")).contains("release")
                        && !calls(method(model, "discardDecoded")).contains("release"),
                "only render-side close can retire resident meshes");
        for (MethodNode method : renderer.methods) {
            if (!method.name.startsWith("lambda$request")) continue;
            check(calls(method).stream().noneMatch(name -> name.equals("registerTextures")
                            || name.equals("registerTexture") || name.equals("getTextureManager")),
                    "background preparation has no GPU registration: " + method.name);
        }
        ClassNode view = readClass(ROOT + "menu/components/implement/other/CosmeticsViewComponent");
        ClassNode preview = readClass(ROOT + "menu/components/implement/other/CosmeticPlayerPreview");
        List<MethodNode> uploadSites = java.util.stream.Stream.concat(view.methods.stream(), preview.methods.stream())
                .filter(candidate -> calls(candidate).contains("uploadPrewarmed")).toList();
        check(uploadSites.size() == 1
                        && calls(uploadSites.getFirst()).stream().filter("uploadPrewarmed"::equals).count() == 1
                        && calls(method(preview, "renderPreview")).contains("island")
                        && !calls(method(view, "render")).contains("uploadPrewarmed"),
                "only the live preview island advances the shared upload budget, including cached-menu frames");
        AbstractInsnNode budget = uploadSites.getFirst().instructions.getFirst();
        while (budget != null && !(budget instanceof MethodInsnNode call && call.name.equals("uploadPrewarmed"))) {
            budget = budget.getNext();
        }
        AbstractInsnNode argument = budget == null ? null : budget.getPrevious();
        while (argument != null && argument.getOpcode() < 0) argument = argument.getPrevious();
        check(argument != null && argument.getOpcode() == Opcodes.ICONST_2,
                "the one live upload site retains the exact two-upload budget");
        check(calls(method(view, "open")).contains("prewarmCatalog")
                        && calls(method(view, "close")).contains("discardPrewarmed"),
                "opening and closing own the prewarm lifecycle");
        ClassNode state = readClass(ROOT + "cosmetics/CosmeticsState");
        check(state.fields.stream().noneMatch(field -> field.name.equals("crownAutoEquipped")
                        || field.name.equals("PHAZE_CROWN_HAT")), "the crown cannot auto-equip again");
        MethodNode constructor = method(state, "<init>");
        check(constructor.instructions.iterator().hasNext() && writesString(constructor, "selectedHat", "None"),
                "new installations start without an equipped crown");
        List<String> loadCalls = calls(method(state, "load"));
        check(loadCalls.stream().filter("validSelection"::equals).count() >= 3,
                "loading validates saved wing and hat selections");
        check(writesString(method(state, "load"), "selectedHat", "None")
                        && writesString(method(state, "load"), "selectedCape", "None"),
                "unavailable legacy selections migrate to None");
        check(calls(method(state, "resolveEntry")).contains("fileExists"),
                "catalog entries require an existing file");
        ClassNode nativeGui = readClass(ROOT + "cosmetics/CosmeticGuiElementRenderer");
        check(nativeGui.superName.equals("net/minecraft/client/gui/render/SpecialGuiElementRenderer"),
                "1.21.11 native special-GUI rendering remains in place");
    }

    private static void decodedOwnership() throws Exception {
        Class<?> frameType = Class.forName("vorga.phazeclient.implement.cosmetics.CosmeticCape$DecodedCapeFrame");
        Constructor<?> frame = frameType.getDeclaredConstructor(NativeImage.class, long.class);
        frame.setAccessible(true);
        Method takeImage = frameType.getDeclaredMethod("takeImage");
        takeImage.setAccessible(true);
        Method discard = CosmeticCape.class.getDeclaredMethod("closeDecoded", List.class);
        discard.setAccessible(true);
        NativeImage transferred = new NativeImage(1, 1, false);
        NativeImage unused = new NativeImage(1, 1, false);
        Object first = frame.newInstance(transferred, 0L);
        Object second = frame.newInstance(unused, 0L);
        AutoCloseable cpuOwner = () -> discard.invoke(null, List.of(first, second));
        try {
            check(takeImage.invoke(first) == transferred && takeImage.invoke(first) == null,
                    "each decoded image transfers ownership only once");
            cpuOwner.close();
            check(transferred.pointer != 0L && unused.pointer == 0L,
                    "discard closes unused CPU images while preserving transferred texture data");
            cpuOwner.close();
            check(unused.pointer == 0L, "cleanup after a partial upload is idempotent");
        } finally {
            transferred.close();
            unused.close();
        }
    }

    private static boolean clearsReference(MethodNode method, String fieldName) {
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof FieldInsnNode field && field.getOpcode() == Opcodes.PUTSTATIC
                    && field.name.equals(fieldName)) {
                AbstractInsnNode previous = instruction.getPrevious();
                while (previous != null && previous.getOpcode() < 0) previous = previous.getPrevious();
                if (previous != null && previous.getOpcode() == Opcodes.ACONST_NULL) return true;
            }
        }
        return false;
    }

    private static boolean writesString(MethodNode method, String fieldName, String value) {
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof FieldInsnNode field && field.getOpcode() == Opcodes.PUTFIELD
                    && field.name.equals(fieldName)) {
                AbstractInsnNode previous = instruction.getPrevious();
                while (previous != null && previous.getOpcode() < 0) previous = previous.getPrevious();
                if (previous instanceof LdcInsnNode constant && value.equals(constant.cst)) return true;
            }
        }
        return false;
    }

    private static ClassNode readClass(String name) throws Exception {
        try (InputStream input = CosmeticsLifecycleChecks.class.getClassLoader().getResourceAsStream(name + ".class")) {
            if (input == null) throw new AssertionError("Missing bytecode: " + name);
            ClassNode node = new ClassNode();
            new ClassReader(input).accept(node, 0);
            return node;
        }
    }

    private static MethodNode method(ClassNode node, String name) {
        return node.methods.stream().filter(method -> method.name.equals(name)).findFirst().orElseThrow();
    }

    private static List<String> calls(MethodNode method) {
        List<String> names = new ArrayList<>();
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode call) names.add(call.name);
        }
        return names;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }
}
