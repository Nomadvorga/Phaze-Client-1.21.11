package vorga.phazeclient.implement.features.modules.other;

import net.minecraft.Bootstrap;
import net.minecraft.SharedConstants;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.ChunkSectionPos;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.SimpleRemapper;
import org.objectweb.asm.tree.*;
import vorga.phazeclient.api.feature.module.setting.implement.SelectSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ValueSetting;
import vorga.phazeclient.base.util.animation.Interpolation;
import vorga.phazeclient.base.util.animation.Interpolations;
import vorga.phazeclient.base.util.shader.ChunkAnimatorShaderPatcher;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Actual column tracking and Sodium packing, with a deterministic clock and no GL/server services. */
public final class ChunkAnimatorChecks {
    private static final String SUBJECT = "vorga/phazeclient/implement/features/modules/other/ChunkAnimator";
    private static final String MIXIN = "vorga/phazeclient/mixins/sodium/DefaultChunkRendererChunkAnimatorMixin";
    private static final String CHECKS = "vorga/phazeclient/implement/features/modules/other/ChunkAnimatorChecks";
    private static final long START = 1_000_000L;
    private static long now = START;
    private static int checks;

    public static void main(String[] args) throws Exception {
        SharedConstants.createGameVersion();
        Bootstrap.initialize();
        Harness harness = new Harness();
        timing(harness);
        removedFadeAndShaderScale(harness);
        directions(harness);
        columnOffsets(harness);
        lateSections(harness);
        firstDrawableFrame(harness);
        shaderFallback(harness);
        vanillaScale(harness);
        disabledAndNonSpatial(harness);
        System.out.println("Chunk animation CPU geometry assertions completed: " + checks);
        integrationContract();
        harness.initializePacker();
        sodiumPayload(harness);
        nonSpatialPayload(harness);
        System.out.println("Chunk animation checks passed: " + checks);
    }

    private static void removedFadeAndShaderScale(Harness harness) throws Exception {
        harness.enabled(true);
        check(!harness.type.getList().contains("Fade"), "Fade is absent from the selectable mode list");
        harness.type.setSelected("Fade");
        check(harness.type.isSelected("Bottom"), "legacy persisted Fade mode normalizes to Bottom");

        harness.type.setSelected("Scale");
        check((int) harness.typeClass.getMethod("getAnimationModeIndex").invoke(harness.subject) == 2,
                "Scale uses the active scale shader branch");
        harness.type.setSelected("Bottom");
        check((int) harness.typeClass.getMethod("getAnimationModeIndex").invoke(harness.subject) == 1,
                "spatial modes retain the offset shader branch");

        String shaderVariant = "#version 330 core\n"
                + "uint _draw_id;\n"
                + "void main() {\n"
                + "    vec3 translation = vec3(0.0);\n"
                + "    vec3 position = _vert_position + translation;\n"
                + "}\n";
        String patched = ChunkAnimatorShaderPatcher.patch(shaderVariant);
        check(patched.contains("u_PhazeChunkAnimMode == 2")
                        && patched.contains("mix(phazeChunkCenter, position, phazeValue)"),
                "Scale shader branch is injected even when shader variants omit Sodium fade/time declarations");
        check(!patched.contains("v_PhazeChunkAnimFade"), "World Animator vertex patch has no Fade path");

        String irisShader = "#version 330 core\n"
                + "uint _draw_id;\n"
                + "vec3 _vert_position;\n"
                + "void main() {\n"
                + "    _vert_init();\n"
                + "    vec3 position = _vert_position + u_RegionOffset;\n"
                + "}\n";
        String irisPatched = ChunkAnimatorShaderPatcher.patch(irisShader);
        check(irisPatched.contains("_vert_position = mix(vec3(8.0), _vert_position, phazeValue)")
                        && irisPatched.indexOf("u_PhazeSectionValue[int(_draw_id) & 255]")
                        < irisPatched.indexOf("vec3 position = _vert_position"),
                "Iris terrain patch animates decoded local coordinates before shader-pack world transforms");

        String regionShader = "#version 330 core\n"
                + "void main() {\n"
                + "    vec3 translation = vec3(0.0);\n"
                + "    vec3 position = _vert_position + translation;\n"
                + "}\n";
        String regionPatched = ChunkAnimatorShaderPatcher.patch(regionShader);
        check(regionPatched.contains("u_PhazeRegionValue")
                        && regionPatched.contains("mix(phazeChunkCenter, position, u_PhazeRegionValue)"),
                "Iris vertex sources without Sodium draw IDs receive the region Scale fallback");

        String regionInitShader = "#version 330 core\n"
                + "vec3 _vert_position;\n"
                + "void main() { _vert_init(); }\n";
        String regionInitPatched = ChunkAnimatorShaderPatcher.patch(regionInitShader);
        check(regionInitPatched.contains("u_PhazeRegionValue")
                        && regionInitPatched.contains("_vert_position = mix(vec3(8.0), _vert_position, phazeValue)"),
                "Iris terrain fallback applies Scale at the shared vertex initialization point");
    }

    private static void integrationContract() throws Exception {
        ClassNode subject = read(SUBJECT);
        check(subject.methods.stream().noneMatch(method -> method.name.equals("writeRegionSectionFadeValues")
                        || method.name.equals("isFadeMode")),
                "removed Fade mode has no remaining animation methods");
        check(subject.fields.stream().noneMatch(field -> field.name.equals("playerYAtRegister")),
                "Distance has no player-altitude reference");
        for (String name : new String[]{"getYOffset", "writeRegionSectionYOffsets", "getRegionMagnitude"}) {
            boolean sharedTiming = false;
            for (AbstractInsnNode instruction : method(subject, name).instructions) {
                if (instruction instanceof MethodInsnNode call) {
                    sharedTiming |= call.owner.equals(SUBJECT) && call.name.equals("offsetMagnitude");
                    check(!call.owner.equals("net/minecraft/client/MinecraftClient"),
                            "offset calculation does not read the player's height: " + name);
                }
            }
            check(sharedTiming, "all render paths use the same Duration/easing calculation: " + name);
        }
        check(hasCall(method(subject, "writeAnimationDirectionPerSection"), SUBJECT, "writeAnimationDirection"),
                "Sodium uses the same sign convention as vanilla and the Iris fallback");
        Set<String> chunkEvents = new java.util.HashSet<>();
        for (AbstractInsnNode instruction : method(subject, "<init>").instructions) {
            if (instruction instanceof FieldInsnNode field && field.owner.equals("net/fabricmc/fabric/api/client/event/lifecycle/v1/ClientChunkEvents")) {
                chunkEvents.add(field.name);
            }
        }
        check(chunkEvents.equals(Set.of("CHUNK_LOAD", "CHUNK_UNLOAD")), "column tracking remains wired to real load/unload events");
        MethodNode vanilla = method(read("vorga/phazeclient/mixins/WorldRendererChunkAnimatorMixin"),
                "phaze$chunkAnimatorModelOffset");
        check(hasCall(vanilla, SUBJECT, "writeAnimationDirection"),
                "vanilla applies the shared direction to its model offset");
        check(hasCall(vanilla, SUBJECT, "writeRegionSectionScaleValues"), "vanilla section matrices consume the shared Scale progress");
        List<AnnotationNode> annotations = new java.util.ArrayList<>();
        if (vanilla.visibleAnnotations != null) annotations.addAll(vanilla.visibleAnnotations);
        if (vanilla.invisibleAnnotations != null) annotations.addAll(vanilla.invisibleAnnotations);
        check(annotations.stream().anyMatch(annotation ->
                        annotation.desc.equals("Lorg/spongepowered/asm/mixin/injection/ModifyArg;")
                                && annotation.values.toString().contains("renderBlockLayers")),
                "vanilla animation targets the 1.21.11 section-uniform GPU path");
        for (AbstractInsnNode instruction : vanilla.instructions) if (instruction instanceof MethodInsnNode call)
            check(!call.owner.startsWith("org/lwjgl/opengl/") && !call.owner.contains("ShaderProgram"),
                    "vanilla animation updates section matrices, not legacy GL uniforms");
        String uniforms = "vorga/phazeclient/base/util/shader/SodiumChunkAnimatorUniforms";
        check(hasCall(method(read(MIXIN), "phaze$uploadChunkColumnAnimation"), uniforms, "upload"),
                "Sodium's real 1.21.11 terrain hook dispatches its uniform uploader");
        MethodNode upload = method(read(uniforms), "upload");
        check(hasCall(upload, SUBJECT, "writeAnimationDirectionPerSection"),
                "Sodium uniforms keep the shared entry-direction contract");
        check(hasCall(upload, SUBJECT, "writeRegionSectionScaleValues"),
                "Sodium shader upload sends Scale progress to the patched vertex path");
        check(hasCall(upload, SUBJECT, "getRegionScaleProgress")
                        && hasCall(upload, "org/lwjgl/opengl/GL20", "glUniform1f"),
                "shader programs without draw IDs upload the Scale fallback progress");
        check(hasCall(upload, SUBJECT, "writeRegionSectionYOffsets")
                        || hasCall(upload, SUBJECT, "getRegionMagnitude"),
                "Sodium must consume the shared column clock/easing or Iris region fallback; native upload timestamps cannot replay late sections");
    }

    private static void timing(Harness harness) throws Exception {
        for (String name : Interpolations.getAllNames()) {
            Interpolation curve = Interpolations.getByName(name);
            for (int distance : new int[]{8, 64, 256}) {
                for (long duration : new long[]{100, 600, 1200, 5000}) {
                    near(harness.magnitude(distance, 0, duration, curve), distance, name + " starts at exactly Distance");
                    near(harness.magnitude(distance, -1, duration, curve), distance, "clock correction retains the entry position");
                    for (long elapsed : new long[]{1, duration / 4, duration / 2, duration - 1}) {
                        float magnitude = harness.magnitude(distance, elapsed, duration, curve);
                        near(magnitude, (float) Math.max(0, distance * (1 - curve.interpolate((double) elapsed / duration))),
                                name + " uses elapsed/Duration, not frame count");
                        check(Float.isFinite(magnitude) && magnitude >= 0, "easing cannot flip the entry direction");
                    }
                    near(harness.magnitude(distance, duration, duration, curve), 0, "lands exactly at Duration");
                    near(harness.magnitude(distance, duration + 1, duration, curve), 0, "stays at its original position");
                }
            }
        }
        near(harness.magnitude(8, 0, 0, Interpolations.LINEAR), 8, "invalid duration has a safe initial frame");
        near(harness.magnitude(8, 1, 0, Interpolations.LINEAR), 0, "invalid duration is clamped to one millisecond");
    }

    private static void directions(Harness harness) throws Exception {
        for (String type : new String[]{"Bottom", "Top", "Side", "Scale"}) {
            harness.type.selected(type);
            for (String side : new String[]{"North", "South", "East", "West"}) {
                harness.side.selected(side);
                float[] expected = switch (type) {
                    case "Bottom" -> new float[]{0, -1, 0};
                    case "Top" -> new float[]{0, 1, 0};
                    case "Side" -> switch (side) {
                        case "North" -> new float[]{0, 0, -1};
                        case "South" -> new float[]{0, 0, 1};
                        case "East" -> new float[]{1, 0, 0};
                        default -> new float[]{-1, 0, 0};
                    };
                    default -> new float[3];
                };
                check(Arrays.equals(harness.direction(false), expected), "vanilla/Iris direction: " + type + "/" + side);
                check(Arrays.equals(harness.direction(true), expected), "Sodium direction: " + type + "/" + side);
            }
        }
    }

    private static void columnOffsets(Harness harness) throws Exception {
        int[] slots = {slot(2, 0, 5), slot(2, 1, 5), slot(2, 2, 5), slot(2, 3, 5)};
        for (String type : new String[]{"Bottom", "Top"}) {
            for (Region region : new Region[]{new Region(0, -64, 0), new Region(-128, 64, 256), new Region(0, 256, 0)}) {
                harness.configure(type);
                long key = harness.freshColumn(region, 2, 5);
                float[] out = new float[256];
                Arrays.fill(out, 999);
                check(harness.offsets(region, slots, out), "freshly loaded column begins animating");
                float sign = type.equals("Bottom") ? -1 : 1;
                for (int y = 0; y < 4; y++) {
                    near(out[slots[y]], 8, "all section heights start at Distance=8");
                    float home = region.originY + y * 16;
                    near(home + out[slots[y]] * sign, home + sign * 8, type + " starts relative to the section, not the player");
                }
                check(harness.columns.size() == 1 && harness.columns.get(key) == START,
                        "all four section slots share one column timestamp");
                check(!harness.pending.contains(key), "first drawable section consumes CHUNK_LOAD exactly once");
                near(out[slot(3, 0, 5)], 0, "reused output clears sections that are not drawable");

                now = START + 150;
                Region higher = new Region(region.originX, region.originY + 64, region.originZ);
                check(harness.offsets(higher, slots, out), "another vertical region joins the same column clock");
                for (int index : slots) near(out[index], 6, "all Y strata share quarter-duration progress");
                near(harness.vanilla(new BlockPos((region.originX >> 4) * 16 + 32, higher.originY,
                        (region.originZ >> 4) * 16 + 80)), 6, "vanilla uses the same column timing as Sodium");
                check(harness.columns.get(key) == START, "later sections cannot restart the timer");

                now = START + 600;
                check(!harness.offsets(region, slots, out), "Sodium finishes at the configured Duration");
                for (float value : out) near(value, 0, "finished region uploads zero offset");
                near(harness.vanilla(new BlockPos(region.originX + 32, region.originY, region.originZ + 80)),
                        0, "vanilla finishes at the same Duration");

                now = START + 10_000;
                harness.columns.clear(); // Equivalent to lazy eviction after completion.
                check(!harness.offsets(region, slots, out) && harness.columns.isEmpty(),
                        "frustum return after eviction cannot register or replay an animation");
                near(harness.vanilla(new BlockPos(region.originX + 32, region.originY, region.originZ + 80)),
                        0, "vanilla frustum return cannot replay an animation either");
                harness.pending.add(key);
                check(harness.offsets(region, slots, out), "a genuine new CHUNK_LOAD can animate the same coordinates again");
                for (int index : slots) near(out[index], 8, "fresh reload starts at full Distance again");
            }
        }
    }

    private static void lateSections(Harness harness) throws Exception {
        harness.configure("Bottom");
        Region region = new Region(-128, -64, -128);
        long key = harness.freshColumn(region, 7, 7);
        float[] out = new float[256];
        check(harness.offsets(region, new int[]{slot(7, 0, 7)}, out), "first section starts its column");
        now = START + 300;
        check(harness.offsets(region, new int[]{slot(7, 3, 7)}, out), "late section joins an in-flight column");
        near(out[slot(7, 3, 7)], 4, "late upload joins halfway, not eight blocks from its home position");
        check(harness.columns.get(key) == START, "late upload retains the original start time");
        now = START + 600;
        check(!harness.offsets(region, new int[]{slot(7, 0, 7), slot(7, 3, 7)}, out), "both early and late sections land together");
    }

    private static void firstDrawableFrame(Harness harness) throws Exception {
        harness.configure("Bottom");
        Region region = new Region(0, -64, 0);
        int[] slots = {
                slot(1, 0, 1), slot(1, 3, 1),
                slot(2, 0, 1), slot(2, 3, 1),
                slot(3, 0, 1), slot(3, 3, 1)
        };
        long first = harness.freshColumn(region, 1, 1);
        long second = harness.freshColumn(region, 2, 1);
        long third = harness.freshColumn(region, 3, 1);
        float[] out = new float[256];

        check(harness.offsets(region, slots, out), "fresh visible columns start on the first drawable frame");
        near(out[slots[0]], 8, "first column starts at Distance");
        near(out[slots[1]], 8, "all vertical sections of the first column start together");
        near(out[slots[2]], 8, "second fresh visible column starts without a global delay");
        near(out[slots[4]], 8, "third fresh visible column starts in the same rendered frame");
        check(harness.columns.containsKey(first) && harness.columns.containsKey(second)
                        && harness.columns.containsKey(third),
                "each visible fresh column gets a first-render timestamp");
        check(harness.columns.get(first) == START && harness.columns.get(second) == START
                        && harness.columns.get(third) == START,
                "animation clocks use first visibility, not load queue order");
        check(!harness.pending.contains(first) && !harness.pending.contains(second) && !harness.pending.contains(third),
                "visible load markers are consumed on the first drawable frame");

        now = START + 300;
        check(harness.offsets(region, slots, out), "active column continues through its configured transition");
        near(out[slots[0]], 4, "active column follows the normal elapsed-time curve");
        near(out[slots[2]], 4, "all visible columns advance from their own first-render time");

        now = START + 600;
        check(!harness.offsets(region, slots, out), "all visible columns finish together at Duration");
        near(out[slots[0]], 0, "finished column returns to its home position");
        near(out[slots[2]], 0, "second visible column returns home with the first");
        near(out[slots[3]], 0, "vertical sections of the second column settle together");
        near(out[slots[4]], 0, "third visible column returns home with the first two");
        check(harness.columns.get(first) == START && harness.columns.get(second) == START
                        && harness.columns.get(third) == START,
                "rendered column timestamps do not serialize or reset one another");

        now = START + 1_200;
        check(!harness.offsets(region, slots, out), "settled columns do not replay on later draws");
        near(out[slots[2]], 0, "second column remains settled");
        near(out[slots[4]], 0, "third column remains settled");

        harness.configure("Scale");
        long scaleFirst = harness.freshColumn(region, 1, 1);
        long scaleSecond = harness.freshColumn(region, 2, 1);
        float[] scaleValues = new float[256];
        check(harness.scales(region, slots, scaleValues), "Scale starts all fresh visible shader columns");
        near(scaleValues[slots[0]], 0, "Scale starts from a collapsed section");
        near(scaleValues[slots[1]], 0, "Scale keeps vertical sections on one shared clock");
        near(scaleValues[slots[2]], 0, "Scale starts the next visible column without a global delay");
        check(harness.columns.containsKey(scaleFirst) && harness.columns.containsKey(scaleSecond),
                "Scale timestamps every fresh visible column on its first drawn frame");
        now = START + 600;
        check(!harness.scales(region, slots, scaleValues), "Scale settles every visible column after Duration");
        near(scaleValues[slots[0]], 1, "Scale restores the first column");
        near(scaleValues[slots[2]], 1, "Scale restores the second column on the same clock");

        harness.configure("Bottom");
        Region adjacentRegion = new Region(128, -64, 0);
        int[] westSlot = {slot(7, 0, 1)};
        int[] eastSlot = {slot(0, 0, 1)};
        long west = harness.freshColumn(region, 7, 1);
        long east = harness.freshColumn(adjacentRegion, 0, 1);
        check(harness.offsets(region, westSlot, out), "first region claims its visible fresh column");
        check(harness.offsets(adjacentRegion, eastSlot, out), "adjacent visible region starts its fresh column immediately");
        check(harness.columns.containsKey(west) && harness.columns.containsKey(east),
                "render-region boundaries do not impose a global animation queue");
        now = START + 600;
        check(!harness.offsets(adjacentRegion, eastSlot, out), "adjacent region settles at its own start time");
        near(out[eastSlot[0]], 0, "adjacent region does not receive a delayed animation");
    }

    private static void shaderFallback(Harness harness) throws Exception {
        for (String type : new String[]{"Bottom", "Top"}) {
            for (int height : new int[]{-64, 64, 256}) {
                harness.configure(type);
                Region region = new Region(128, height, -128);
                int[] slots = {0};
                harness.freshColumn(region, 0, 0);
                near(harness.fallback(region, slots), 8, "Iris fallback starts at Distance");
                long key = ChunkSectionPos.asLong(8, height >> 4, -8);
                now = START + 300;
                near(harness.fallback(region, new int[]{0, 1, 2, 3}), 4, "new drawable sections do not restart a fallback region");
                check(harness.regions.get(key) == START, "fallback region retains its initial timestamp");
                now = START + 600;
                near(harness.fallback(region, slots), 0, "Iris fallback reaches home at Duration");
                now = START + 10_000;
                near(harness.fallback(region, slots), 0, "Iris fallback frustum return does not restart the region");
            }
        }

        harness.configure("Scale");
        Region scaleRegion = new Region(128, -64, -128);
        int[] scaleSlots = {0, 1, 2, 3};
        harness.freshColumn(scaleRegion, 0, 0);
        near(harness.regionScale(scaleRegion, scaleSlots), 0,
                "Iris region Scale starts when fresh geometry is first drawn");
        now = START + 300;
        near(harness.regionScale(scaleRegion, scaleSlots), 0.5F, "Iris region Scale advances linearly");
        now = START + 600;
        near(harness.regionScale(scaleRegion, scaleSlots), 1, "Iris region Scale reaches identity at Duration");
    }

    private static void sodiumPayload(Harness harness) throws Exception {
        Region region = new Region(0, -64, 0);
        int[] slots = {slot(1, 0, 2), slot(1, 1, 2), slot(1, 2, 2), slot(1, 3, 2)};
        for (String type : new String[]{"Bottom", "Top"}) {
            harness.configure(type);
            harness.freshColumn(region, 1, 2);
            float sign = type.equals("Bottom") ? -1 : 1;
            for (int elapsed : new int[]{0, 150, 300, 599, 600}) {
                now = START + elapsed;
                float[] vec4 = new float[1024];
                Arrays.fill(vec4, 999);
                check(harness.pack(region, slots, 1, vec4) == (elapsed < 600), "actual Sodium packer reports active payloads only before Duration");
                for (int index = 0; index < 256; index++) {
                    boolean drawable = index >= slots[0] && index <= slots[3];
                    near(vec4[index * 4], 0, "vertical entry does not shift X");
                    near(vec4[index * 4 + 1], drawable ? sign * 8 * (1 - elapsed / 600.0F) : 0,
                            "UBO stores magnitude times direction exactly once");
                    near(vec4[index * 4 + 2], 0, "vertical entry does not shift Z");
                    near(vec4[index * 4 + 3], 1, "offset payload preserves scale identity");
                }
            }
        }
    }

    private static void disabledAndNonSpatial(Harness harness) throws Exception {
        Region region = new Region(0, 64, 0);
        int[] slots = {0, 1, 2, 3};
        for (String type : new String[]{"Scale"}) {
            harness.configure(type);
            harness.freshColumn(region, 0, 0);
            float[] offsets = new float[256];
            check(!harness.offsets(region, slots, offsets), "non-spatial modes do not translate sections");
            near(harness.vanilla(new BlockPos(0, 64, 0)), 0, "non-spatial modes retain vanilla position");
        }
        harness.configure("Bottom");
        harness.freshColumn(region, 0, 0);
        harness.enabled(false);
        float[] out = new float[256];
        Arrays.fill(out, 999);
        check(!harness.offsets(region, slots, out), "disabled animator cannot move chunks");
        for (float value : out) near(value, 0, "disabled output clears old offsets");
        near(harness.vanilla(new BlockPos(0, 64, 0)), 0, "disabled vanilla path leaves the chunk at home");
        harness.reset.invoke(harness.subject);
        check(harness.columns.isEmpty() && harness.regions.isEmpty() && harness.pending.isEmpty(),
                "world reset clears all animation trackers");
    }

    private static void nonSpatialPayload(Harness harness) throws Exception {
        Region region = new Region(0, 64, 0);
        int[] slots = {0, 1, 2, 3};
        for (String type : new String[]{"Scale"}) {
            harness.configure(type);
            harness.freshColumn(region, 0, 0);
            float[] vec4 = new float[1024];
            int mode = 2;
            check(harness.pack(region, slots, mode, vec4), "Scale progress uses the active shader mode");
            near(vec4[3], 0, "Scale begins at zero progress");
            now = START + 600;
            check(!harness.pack(region, slots, mode, vec4), "Scale finishes at Duration");
            near(vec4[3], 1, "Scale restores full progress");
        }
    }

    private static void vanillaScale(Harness harness) throws Exception {
        Region region = new Region(-128, -64, 256);
        int[] slots = {slot(2, 0, 5), slot(2, 1, 5), slot(2, 2, 5), slot(2, 3, 5)};
        BlockPos origin = new BlockPos(region.originX + 32, region.originY, region.originZ + 80);
        for (boolean vanillaFirst : new boolean[]{true, false}) {
            harness.configure("Scale");
            harness.easing.selected("Bounce"); // Scale stays linear, regardless of slide easing.
            long key = harness.freshColumn(region, 2, 5);
            float[] payload = new float[256];
            if (vanillaFirst) near(harness.scale(origin), 0, "vanilla starts a fresh Scale column at zero");
            check(harness.scales(region, slots, payload), "per-section writer joins the same fresh Scale column");
            near(harness.scale(origin), 0, "renderer order does not change the first Scale frame");
            for (int elapsed : new int[]{150, 300, 599, 600}) {
                now = START + elapsed;
                harness.scales(region, slots, payload);
                for (int index : slots) {
                    float expected = elapsed / 600F;
                    near(payload[index], expected, "per-section writer keeps the source linear Scale ramp");
                    near(harness.scale(origin.withY(region.originY + (index & 3) * 16)), expected,
                            "single-section and region Scale preserve all section heights on one clock");
                }
                check(harness.columns.get(key) == START, "Scale sections cannot restart the column timer");
            }
            now = START + 10_000;
            harness.columns.clear();
            near(harness.scale(origin), 1, "frustum return after eviction never replays Scale");
            harness.enabled(false);
            near(harness.scale(origin), 1, "disabled vanilla Scale is identity");
            harness.enabled(true);
            harness.type.selected("Bottom");
            near(harness.scale(origin), 1, "spatial modes cannot accidentally shrink vanilla sections");
        }
    }

    /** Test-only replacement for System.currentTimeMillis in the isolated compiled animator. */
    public static long currentTimeMillis() { return now; }

    /** Only the three coordinate getters used by the real CPU-side Sodium packer. */
    public record Region(int originX, int originY, int originZ) {
        public int getOriginX() { return originX; }
        public int getOriginY() { return originY; }
        public int getOriginZ() { return originZ; }
    }

    private static final class Harness {
        final Class<?> typeClass;
        final Object subject;
        final SelectSetting type, side, easing;
        final ValueSetting distance, duration;
        final Map<Long, Long> columns, regions;
        final Set<Long> pending;
        final Method reset, magnitude, direction, sectionDirection, offsets, vanilla, scale, fallback, regionScale;
        Method pack;
        int[] packedSlots;
        final OfflineClasses loader;

        @SuppressWarnings("unchecked")
        Harness() throws Exception {
            loader = new OfflineClasses();
            ClassNode node = read(SUBJECT);
            // Bypass unrelated server-policy services and their persisted client ID.
            // The real settings and animation methods stay intact. Event wiring is
            // checked above; its callbacks are not installed in a non-Fabric JVM.
            check(node.methods.stream().noneMatch(method -> method.name.equals("isEnabled")), "offline eligibility does not overwrite animator logic");
            MethodNode eligibility = new MethodNode(Opcodes.ACC_PUBLIC, "isEnabled", "()Z", null, null);
            eligibility.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
            eligibility.instructions.add(new FieldInsnNode(Opcodes.GETFIELD, "vorga/phazeclient/api/feature/module/Module", "state", "Z"));
            eligibility.instructions.add(new InsnNode(Opcodes.IRETURN));
            node.methods.add(eligibility);
            MethodNode constructor = method(node, "<init>");
            boolean registration = false;
            int removedRegistrations = 0;
            for (AbstractInsnNode instruction = constructor.instructions.getFirst(); instruction != null;) {
                AbstractInsnNode next = instruction.getNext();
                if (instruction instanceof FieldInsnNode field
                        && field.owner.equals("net/fabricmc/fabric/api/client/event/lifecycle/v1/ClientChunkEvents")) registration = true;
                if (registration) {
                    if (instruction instanceof MethodInsnNode call && call.name.equals("register")) {
                        registration = false;
                        removedRegistrations++;
                    }
                    constructor.instructions.remove(instruction);
                }
                instruction = next;
            }
            check(removedRegistrations == 2 && !registration, "offline fixture isolates only the two Fabric event registrations");
            for (MethodNode method : node.methods) {
                for (AbstractInsnNode instruction : method.instructions) {
                    if (instruction instanceof MethodInsnNode call && call.owner.equals("java/lang/System")
                            && call.name.equals("currentTimeMillis")) call.owner = CHECKS;
                }
            }
            typeClass = loader.define(node);
            subject = typeClass.getMethod("getInstance").invoke(null);
            type = (SelectSetting) typeClass.getField("animationType").get(subject);
            side = (SelectSetting) typeClass.getField("directionSide").get(subject);
            easing = (SelectSetting) typeClass.getField("easing").get(subject);
            distance = (ValueSetting) typeClass.getField("distance").get(subject);
            duration = (ValueSetting) typeClass.getField("duration").get(subject);
            columns = (Map<Long, Long>) field(typeClass, "firstSeenMs").get(subject);
            regions = (Map<Long, Long>) field(typeClass, "regionFirstSeenMs").get(subject);
            pending = (Set<Long>) field(typeClass, "pendingAnimationKeys").get(subject);
            reset = typeClass.getMethod("resetTracker");
            magnitude = accessibleMethod(typeClass, "offsetMagnitude", int.class, long.class, long.class, Interpolation.class);
            direction = typeClass.getMethod("writeAnimationDirection", float[].class);
            sectionDirection = typeClass.getMethod("writeAnimationDirectionPerSection", float[].class);
            offsets = typeClass.getMethod("writeRegionSectionYOffsets", int.class, int.class, int.class, int[].class, int.class, float[].class);
            vanilla = typeClass.getMethod("getYOffset", BlockPos.class);
            scale = typeClass.getMethod("writeRegionSectionScaleValues", int.class, int.class, int.class,
                    int[].class, int.class, float[].class);
            fallback = typeClass.getMethod("getRegionMagnitude", int.class, int.class, int.class, int[].class, int.class);
            regionScale = typeClass.getMethod("getRegionScaleProgress", int.class, int.class, int.class,
                    int[].class, int.class);
        }

        void initializePacker() throws Exception {
            // Run the compiled CPU packer, not a hand-written copy of its math.
            // Strip only GL hooks and replace RenderRegion with the coordinate fixture.
            ClassNode packer = read(MIXIN);
            packer.methods.removeIf(method -> !Set.of("phaze$fillIdentity", "phaze$packAnimData").contains(method.name));
            packer.fields.removeIf(field -> !Set.of("PHAZE$DIR", "PHAZE$SLOT_BUFFER", "PHAZE$SCALAR_SCRATCH").contains(field.name));
            packer.visibleAnnotations = packer.invisibleAnnotations = null;
            MethodNode init = new MethodNode(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
            for (FieldNode array : packer.fields) {
                init.instructions.add(new IntInsnNode(Opcodes.SIPUSH, array.name.equals("PHAZE$DIR") ? 3 : 256));
                init.instructions.add(new IntInsnNode(Opcodes.NEWARRAY, array.desc.equals("[I") ? Opcodes.T_INT : Opcodes.T_FLOAT));
                init.instructions.add(new FieldInsnNode(Opcodes.PUTSTATIC, MIXIN, array.name, array.desc));
            }
            init.instructions.add(new InsnNode(Opcodes.RETURN));
            packer.methods.add(init);
            ClassNode remapped = new ClassNode();
            packer.accept(new ClassRemapper(remapped, new SimpleRemapper(Map.of(
                    MIXIN, CHECKS + "OfflinePacker",
                    "net/caffeinemc/mods/sodium/client/render/chunk/region/RenderRegion", CHECKS + "$Region"))));
            Class<?> packerClass = loader.define(remapped);
            pack = accessibleMethod(packerClass, "phaze$packAnimData", typeClass, Region.class, int.class, int.class, float[].class);
            packedSlots = (int[]) field(packerClass, "PHAZE$SLOT_BUFFER").get(null);
        }

        void configure(String animation) throws Exception {
            reset.invoke(subject);
            enabled(true);
            type.selected(animation);
            easing.selected("Linear");
            distance.setValue(8);
            duration.setValue(600);
            now = START;
        }

        void enabled(boolean enabled) throws Exception { typeClass.getField("state").setBoolean(subject, enabled); }

        long freshColumn(Region region, int x, int z) {
            long key = ChunkPos.toLong((region.originX >> 4) + x, (region.originZ >> 4) + z);
            pending.add(key);
            return key;
        }

        float magnitude(int distance, long elapsed, long duration, Interpolation curve) throws Exception {
            return (float) magnitude.invoke(null, distance, elapsed, duration, curve);
        }

        float[] direction(boolean perSection) throws Exception {
            float[] out = {99, 99, 99};
            (perSection ? sectionDirection : direction).invoke(subject, (Object) out);
            return out;
        }

        boolean offsets(Region region, int[] slots, float[] out) throws Exception {
            return (boolean) offsets.invoke(subject, region.originX, region.originY, region.originZ, slots, slots.length, out);
        }

        float vanilla(BlockPos position) throws Exception { return (float) vanilla.invoke(subject, position); }
        float scale(BlockPos position) throws Exception {
            float[] values = new float[256];
            scales(new Region(position.getX(), position.getY(), position.getZ()), new int[]{0}, values);
            return values[0];
        }

        boolean scales(Region region, int[] slots, float[] values) throws Exception {
            return (boolean) scale.invoke(subject, region.originX, region.originY, region.originZ, slots, slots.length, values);
        }

        float fallback(Region region, int[] slots) throws Exception {
            return (float) fallback.invoke(subject, region.originX, region.originY, region.originZ, slots, slots.length);
        }

        float regionScale(Region region, int[] slots) throws Exception {
            return (float) regionScale.invoke(subject, region.originX, region.originY, region.originZ, slots, slots.length);
        }

        boolean pack(Region region, int[] slots, int mode, float[] vec4) throws Exception {
            System.arraycopy(slots, 0, packedSlots, 0, slots.length);
            return (boolean) pack.invoke(null, subject, region, slots.length, mode, vec4);
        }
    }

    private static final class OfflineClasses extends ClassLoader {
        OfflineClasses() { super(ChunkAnimatorChecks.class.getClassLoader()); }

        Class<?> define(ClassNode node) {
            ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
            node.accept(writer);
            byte[] bytes = writer.toByteArray();
            return defineClass(node.name.replace('/', '.'), bytes, 0, bytes.length);
        }
    }

    private static int slot(int x, int y, int z) { return (x << 5) | (z << 2) | y; }

    private static ClassNode read(String name) throws Exception {
        try (InputStream input = ChunkAnimatorChecks.class.getClassLoader().getResourceAsStream(name + ".class")) {
            if (input == null) throw new AssertionError("Missing class " + name);
            ClassNode node = new ClassNode();
            new ClassReader(input).accept(node, ClassReader.SKIP_DEBUG);
            return node;
        }
    }

    private static MethodNode method(ClassNode node, String name) {
        return node.methods.stream().filter(method -> method.name.equals(name)).findFirst().orElseThrow();
    }

    private static boolean hasCall(MethodNode method, String owner, String name) {
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode call && call.owner.equals(owner) && call.name.equals(name)) return true;
        }
        return false;
    }

    private static Method accessibleMethod(Class<?> type, String name, Class<?>... arguments) throws Exception {
        Method method = type.getDeclaredMethod(name, arguments);
        method.setAccessible(true);
        return method;
    }

    private static Field field(Class<?> type, String name) throws Exception {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static void near(float actual, float expected, String message) {
        check(Math.abs(actual - expected) <= 0.0001F, message + ": " + actual + " != " + expected);
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
}
