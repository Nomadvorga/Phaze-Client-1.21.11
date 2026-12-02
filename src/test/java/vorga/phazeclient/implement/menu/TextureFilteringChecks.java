package vorga.phazeclient.implement.menu;

import com.google.gson.JsonParser;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Offline guards against deferred shader selection followed by ambient GL texture mutations. */
public final class TextureFilteringChecks {
    private static final String MENU = "vorga/phazeclient/implement/menu/";
    private static final String GL_STATE = "com/mojang/blaze3d/opengl/GlStateManager";
    private static int checks;

    public static void main(String[] args) throws Exception {
        for (String name : List.of(
                "vorga/phazeclient/api/system/shape/implement/Image",
                MENU + "components/implement/other/BackgroundComponent",
                MENU + "components/implement/window/implement/settings/color/component/AlphaComponent",
                MENU + "components/implement/window/implement/settings/color/component/SaturationComponent",
                MENU + "components/implement/window/implement/settings/color/SettingColorPickerWindow",
                MENU + "components/implement/window/implement/settings/itempicker/ItemPickerColorWindow")) {
            for (MethodNode method : read(name).methods) {
                List<MethodInsnNode> calls = calls(method);
                check(calls.stream().noneMatch(call -> call.name.toLowerCase().contains("texparameter")
                                || call.name.equals("setFilter")),
                        name + "." + method.name + " never mutates ambient texture filtering during drawing");
                check(calls.stream().noneMatch(call -> call.name.startsWith("glGet")),
                        name + "." + method.name + " adds no per-draw GL queries");
            }
        }
        ClassNode font = read(MENU + "loading/LoadingFont");
        MethodNode load = font.methods.stream().filter(method -> method.name.equals("load")).findFirst().orElseThrow();
        MethodNode close = font.methods.stream().filter(method -> method.name.equals("close")).findFirst().orElseThrow();
        check(calls(load).stream().anyMatch(call -> call.owner.equals(GL_STATE)
                        && call.name.equals("_genTexture") && call.desc.equals("()I")), "bootstrap allocates through Minecraft's 1.21.11 texture lifecycle");
        check(calls(close).stream().anyMatch(call -> call.owner.equals(GL_STATE)
                        && call.name.equals("_deleteTexture") && call.desc.equals("(I)V")), "bootstrap disposal invalidates all cached texture bindings");
        check(calls(close).stream().noneMatch(call -> call.name.equals("glDeleteTextures")), "no raw bootstrap texture disposal");
        int bind = calls(load).stream().filter(call -> call.owner.equals(GL_STATE) && call.name.equals("_bindTexture"))
                .mapToInt(load.instructions::indexOf).min().orElseThrow();
        int filter = calls(load).stream().filter(call -> call.name.equals("glTexParameteri")).mapToInt(load.instructions::indexOf).min().orElseThrow();
        check(bind < filter, "bootstrap atlas is explicitly bound before filtering/upload");
        ClassNode glState = read(GL_STATE);
        for (String method : List.of("_genTexture", "_deleteTexture", "_activeTexture", "_bindTexture")) {
            check(glState.methods.stream().anyMatch(member -> member.name.equals(method)
                            && (member.access & Opcodes.ACC_STATIC) != 0),
                    "bootstrap lifecycle/cache method exists in the real Minecraft API: " + method);
        }
        for (String name : List.of("LoadingFont", "LoadingGlState", "BootstrapLoadingRenderer")) {
            check(read(MENU + "loading/" + name).methods.stream().flatMap(method -> calls(method).stream())
                            .noneMatch(call -> call.name.equals("glBindTexture") || call.name.equals("glActiveTexture")),
                    "bootstrap texture units/bindings always go through the Minecraft cache: " + name);
            check(read(MENU + "loading/" + name).methods.stream().flatMap(method -> calls(method).stream())
                            .filter(call -> call.name.equals("_bindTexture") || call.name.equals("_activeTexture"))
                            .allMatch(call -> call.owner.equals(GL_STATE) && call.desc.equals("(I)V")),
                    "bootstrap uses the 1.21.11 cache owner and signature: " + name);
        }
        for (String file : List.of("back_arrow", "settings", "trash", "reset", "file", "file_import", "edit", "share")) {
            linear("assets/minecraft/textures/" + file + ".png");
        }
        for (String file : List.of("hue", "alpha", "triangle")) linear("assets/minecraft/textures/color_picker/" + file + ".png");
        linear("assets/phaze/textures/menu/cross.png");
        msdfIconSmoothing();
        roundedOutlineCoverage();
        nativeMixedStream();
        // Preserve Image's raster fallback quality even if the MSDF icon atlas is unavailable.
        try (var files = Files.list(Path.of("src/main/resources/assets/phaze/textures/modules"))) {
            for (Path png : files.filter(file -> file.toString().endsWith(".png")).toList()) {
                linear("assets/phaze/textures/modules/" + png.getFileName());
            }
        }
        check(TextureFilteringChecks.class.getClassLoader().getResource("assets/minecraft/textures/atlas/blocks.png.mcmeta") == null,
                "does not override vanilla atlas filtering or mipmap policy");
        System.out.println("Texture filtering checks passed: " + checks + " (no GL context)");
    }

    private static void msdfIconSmoothing() throws Exception {
        String atlas = Files.readString(Path.of("src/main/java/vorga/phazeclient/implement/menu/UiMsdfIconAtlas.java"));
        check(atlas.contains("private static final float SMOOTHNESS = 0.30F;"), "icon-only ramp is capped at .30");
        check(atlas.contains("float iconSmoothness = Math.min(smoothness, SMOOTHNESS);"), "caller values cannot soften icon ramp");
        check(atlas.contains("MsdfBatch.beginIcon(view, distanceRange, thickness, iconSmoothness)"), "deferred icon ramp is bounded");
        check(atlas.contains("color, distanceRange, thickness, iconSmoothness,"), "eager native icon ramp is equally bounded");
        try (var input = TextureFilteringChecks.class.getClassLoader().getResourceAsStream("assets/phaze/msdf/ui_icons.json")) {
            check(input != null, "icon atlas metadata is packaged");
            var root = JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonObject();
            boolean cross = false;
            for (var entry : root.getAsJsonArray("icons")) {
                var icon = entry.getAsJsonObject();
                if ("minecraft:textures/cross.png".equals(icon.get("id").getAsString())) {
                    check(icon.has("atlasBounds") && icon.has("inkBounds"), "config cross has final source cell and ink bounds");
                    cross = true;
                }
            }
            check(cross, "final source cross is addressable in the MSDF atlas");
        }
    }

    private static void roundedOutlineCoverage() throws Exception {
        String eager = Files.readString(Path.of("src/main/resources/assets/phaze/shaders/core/round.fsh"));
        String batched = Files.readString(Path.of("src/main/resources/assets/phaze/shaders/core/gui_batched.fsh"));
        for (String fragment : List.of("length(vec2(dFdx(distance), dFdy(distance)))",
                "float shapeCoverage = 1.0 - smoothstep(-halfAa, halfAa, distance);",
                "float strokeWidth = max(thickness - aa, 0.0);",
                "float fillCoverage = 1.0 - smoothstep(-strokeWidth - halfAa, -strokeWidth + halfAa, distance);",
                "float borderCoverage = max(shapeCoverage - fillCoverage, 0.0);")) {
            check(eager.contains(fragment) && batched.contains(fragment), "both shaders preserve final SDF stroke step: " + fragment);
        }
        check(!eager.contains("smoothstep(thickness - 2.0, thickness, abs(distance))")
                && !batched.contains("smoothstep(thickness - 2.0, thickness, abs(distance))"), "old thin-stroke fade band is gone");
        String rectangle = Files.readString(Path.of("src/main/java/vorga/phazeclient/api/system/shape/batched/BatchedRectangle.java"));
        check(rectangle.contains("Math.max(1, softness) / pixelScale"), "zero-softness/downscaled geometry keeps physical AA padding");
        String bounds = Files.readString(Path.of("src/main/java/vorga/phazeclient/base/util/render/ScissorBounds.java"));
        check(bounds.contains("Math.floor(y * scale)") && bounds.contains("Math.ceil((y + height) * scale)"),
                "fractional clip boundaries round outward after physical scaling");
    }

    private static void nativeMixedStream() throws Exception {
        for (String name : List.of("vorga/phazeclient/api/system/shape/batched/NativeGuiStream",
                "vorga/phazeclient/api/system/shape/batched/GuiBatch", "vorga/phazeclient/api/system/draw/GpuDraw")) {
            for (MethodNode method : read(name).methods) {
                check(calls(method).stream().noneMatch(call -> call.owner.startsWith("org/lwjgl/opengl/")
                                || call.name.startsWith("glGet") || call.name.equals("mapBuffer") || call.name.equals("awaitCompletion")),
                        name + "." + method.name + " has no raw GL path or blocking GPU readback");
            }
        }
        var pipeline = JsonParser.parseString(Files.readString(Path.of(
                "src/main/resources/assets/phaze/shaders/core/gui_batched.json"))).getAsJsonObject();
        check(pipeline.getAsJsonArray("samplers").size() == 8, "eight explicit texture slots are packaged");
        check(pipeline.getAsJsonArray("attributes").size() == 9, "native pipeline uses nine vertex attributes");
        String shader = Files.readString(Path.of("src/main/resources/assets/phaze/shaders/core/gui_batched.fsh"));
        check(shader.contains("flat in vec4 vClip;") && shader.contains("flat in vec4 vEffects;"), "clip/effects belong to each primitive");
        check(shader.indexOf("fwidth(vTexCoord)") < shader.lastIndexOf("discard;"), "derivatives precede pixel-dependent clipping");
    }

    private static void linear(String png) throws Exception {
        try (InputStream image = TextureFilteringChecks.class.getClassLoader().getResourceAsStream(png);
             InputStream metadata = TextureFilteringChecks.class.getClassLoader().getResourceAsStream(png + ".mcmeta")) {
            check(image != null && metadata != null, "bundled UI image and filter metadata are packaged: " + png);
            var texture = JsonParser.parseReader(new InputStreamReader(metadata, StandardCharsets.UTF_8))
                    .getAsJsonObject().getAsJsonObject("texture");
            check(texture != null && texture.get("blur").getAsBoolean(), "UI-only linear filter is defined at load time: " + png);
        }
    }

    private static ClassNode read(String name) throws Exception {
        try (InputStream input = TextureFilteringChecks.class.getClassLoader().getResourceAsStream(name + ".class")) {
            if (input == null) throw new AssertionError("Missing class " + name);
            ClassNode node = new ClassNode();
            new ClassReader(input).accept(node, 0);
            return node;
        }
    }

    private static List<MethodInsnNode> calls(MethodNode method) {
        List<MethodInsnNode> calls = new ArrayList<>();
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode call) calls.add(call);
        }
        return calls;
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
}
