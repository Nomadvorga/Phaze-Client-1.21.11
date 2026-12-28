package vorga.phazeclient.api.system.render;

import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.systems.ProjectionType;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.systems.VertexSorter;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.UniformType;
import net.minecraft.client.render.*;
import net.minecraft.client.render.entity.state.PlayerEntityRenderState;
import net.minecraft.client.util.BufferAllocator;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import vorga.phazeclient.api.system.draw.GpuDraw;
import vorga.phazeclient.api.system.hud.HudPassState;
import vorga.phazeclient.api.system.nametag.NametagBatchRenderer;
import vorga.phazeclient.implement.features.modules.integration.FTHelperRenderer;
import vorga.phazeclient.implement.features.modules.integration.HolyWorldHelperRenderer;
import vorga.phazeclient.implement.features.modules.overlay.HitRange;
import vorga.phazeclient.implement.features.modules.trajectory.PredictionsRenderer;
import vorga.phazeclient.implement.hitrange.HitRangeCircleRenderer;
import vorga.phazeclient.mixins.RenderLayerSetupAccessor;
import vorga.phazeclient.mixins.RenderPipelineFormatAccessor;

import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;

public final class WorldOverlayRenderer {
    private static final Map<Key, Batch> BATCHES = new LinkedHashMap<>();
    private static final Map<Key, RenderPipeline> PIPELINES = new LinkedHashMap<>();
    // The cache may contain hundreds of idle atlas pages. Only visit this frame's writers on submission.
    private enum Stage { SURFACES, LINES, BACKDROPS, LABEL_TEXT, GLYPHS }
    private static final List<List<Batch>> ACTIVE = List.of(new ArrayList<>(), new ArrayList<>(),
            new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
    private static final LabelDepth LABEL_DEPTH = new LabelDepth();
    private static final Identifier LABEL_PAGE = Identifier.of("phaze", "nametag_page");
    private static final Identifier BACKDROP = Identifier.of("phaze", "nametag_backdrop");
    private static final Identifier TEXTURED = Identifier.of("phaze", "textured");
    // Line widths and label radii live in vertex attributes, so they never split a stream.
    private static final Key LINE_DEPTH = geometry(VertexFormat.DrawMode.LINES, VertexFormats.POSITION_COLOR_NORMAL_LINE_WIDTH, true);
    private static final Key LINE_VISIBLE = geometry(VertexFormat.DrawMode.LINES, VertexFormats.POSITION_COLOR_NORMAL_LINE_WIDTH, false);
    private static final Key FACE_DEPTH = geometry(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR, true);
    private static final Key FACE_VISIBLE = geometry(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR, false);
    private static final Key BACKDROP_DEPTH = backdrop(true);
    private static final Key BACKDROP_VISIBLE = backdrop(false);
    private static final Key PLAIN_DEPTH = plain(true);
    private static final Key PLAIN_VISIBLE = plain(false);
    private static final MatrixStack OVERLAY_MATRICES = new MatrixStack();
    private static final Matrix4f VIEW = new Matrix4f();
    private static final Matrix4f PROJECTION = new Matrix4f();
    private static RawProjectionMatrix projectionBuffer;
    private static boolean recording;
    private static long frame;
    private static Vec3d camera;
    private static RenderTickCounter tickCounter;
    private static final PlayerEntityRenderState SELF_STATE = new PlayerEntityRenderState();
    private static final MatrixStack PLAYER_MATRICES = new MatrixStack();
    private WorldOverlayRenderer() {}

    public static void beginFrame(Matrix4f view, Matrix4f projection, Camera worldCamera, RenderTickCounter counter) {
        if (IrisCompat.isShadowPass()) return;
        if (recording) discardActive(); // previous world pass was interrupted
        if ((frame & 63) == 0) retireIdleBatches();
        frame++;
        LABEL_DEPTH.beginFrame();
        VIEW.set(view);
        PROJECTION.set(projection);
        camera = worldCamera.getCameraPos();
        tickCounter = counter;
        recording = true;
    }

    private static void retireIdleBatches() {
        for (var iterator = BATCHES.entrySet().iterator(); iterator.hasNext();) {
            Batch batch = iterator.next().getValue();
            if (frame - batch.lastUsed > 300) {
                batch.allocator.close();
                iterator.remove();
            }
        }
    }

    public static boolean isRecording() { return recording && !IrisCompat.isShadowPass(); }

    public static Matrix4f projectionMatrix() { return projectionMatrix(new Matrix4f()); }
    public static Matrix4f projectionMatrix(Matrix4f target) { return target.set(PROJECTION); }

    public static BufferBuilder buffer(VertexFormat.DrawMode mode, VertexFormat format, float width, boolean depth) {
        if (mode == VertexFormat.DrawMode.LINES && format == VertexFormats.POSITION_COLOR_NORMAL_LINE_WIDTH) {
            return buffer(depth ? LINE_DEPTH : LINE_VISIBLE);
        }
        if (mode == VertexFormat.DrawMode.QUADS && format == VertexFormats.POSITION_COLOR) {
            return buffer(depth ? FACE_DEPTH : FACE_VISIBLE);
        }
        return buffer(geometry(mode, format, depth));
    }

    private static Key geometry(VertexFormat.DrawMode mode, VertexFormat format, boolean depth) {
        return new Key(mode, format, null, 1, depth, null, false, false);
    }

    private static Key backdrop(boolean depth) {
        return new Key(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_TEXTURE_COLOR,
                BACKDROP, 1, depth, null, false, false);
    }

    private static Key plain(boolean depth) {
        return new Key(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR,
                BACKDROP, 1, depth, null, false, false);
    }

    public static BufferBuilder plainLabelBuffer(boolean depth) {
        return buffer(depth ? PLAIN_DEPTH : PLAIN_VISIBLE);
    }

    public static BufferBuilder nametagBuffer(boolean depth) {
        return buffer(depth ? BACKDROP_DEPTH : BACKDROP_VISIBLE);
    }

    public static BufferBuilder texturedBuffer(Identifier texture, boolean depth) {
        return buffer(new Key(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_TEXTURE_COLOR, texture, 1, depth, null, false, false));
    }

    // Iris extends the world glyph format while collecting vertices. These batches are consumed
    // after world rendering, using the original font pipeline and its unextended stride.
    private static final VertexFormat OVERLAY_GLYPH = overlayGlyphFormat();

    private static VertexFormat overlayGlyphFormat() {
        VertexFormat vanilla = VertexFormats.POSITION_COLOR_TEXTURE_LIGHT;
        var layout = VertexFormat.builder();
        for (var element : vanilla.getElements()) layout.add(vanilla.getElementName(element), element);
        VertexFormat copy = layout.build();
        if (!copy.equals(vanilla)) throw new IllegalStateException("Unexpected glyph layout");
        return copy;
    }

    private static VertexFormat deferredFormat(RenderLayer layer) {
        var pipeline = layer.getRenderPipeline();
        return pipeline instanceof RenderPipelineFormatAccessor declared
                ? declared.phaze$getDeclaredFormat() : pipeline.getVertexFormat();
    }

    private static BufferBuilder buffer(Key key) {
        Batch batch = BATCHES.computeIfAbsent(key, ignored -> new Batch());
        batch.lastUsed = frame;
        if (batch.builder == null) {
            batch.activeKey = key;
            ACTIVE.get(key.stage().ordinal()).add(batch);
            VertexFormat format = key.format == VertexFormats.POSITION_COLOR_TEXTURE_LIGHT ? OVERLAY_GLYPH : key.format;
            batch.builder = new BufferBuilder(batch.allocator, key.mode, format);
        }
        return batch.builder;
    }

    // The font renderer asks for a buffer per glyph. Reuse the last writer only within its pass.
    private static RenderLayer lastLayer;
    private static BufferBuilder lastWriter;

    public static final VertexConsumerProvider CONSUMERS = layer -> {
        if (lastLayer == layer && lastWriter != null) return lastWriter;
        if (layer.getVertexFormat() == VertexFormats.POSITION_COLOR_NORMAL_LINE_WIDTH && layer == RenderLayers.lines()) {
            return buffer(VertexFormat.DrawMode.LINES, VertexFormats.POSITION_COLOR_NORMAL_LINE_WIDTH, 1, true);
        }
        if (layer.getVertexFormat() == VertexFormats.POSITION_COLOR) {
            return buffer(layer.getDrawMode(), layer.getVertexFormat(), 1, true);
        }
        BufferBuilder writer = buffer(new Key(layer.getDrawMode(), deferredFormat(layer), null, 1, true, layer, false, false));
        lastLayer = layer;
        lastWriter = writer;
        return writer;
    };

    private static RenderLayer lastLabelLayer;
    private static BufferBuilder lastLabelWriter;
    public static final VertexConsumerProvider LABELS = layer -> {
        if (lastLabelLayer == layer && lastLabelWriter != null) return lastLabelWriter;
        BufferBuilder writer = buffer(new Key(layer.getDrawMode(), deferredFormat(layer), LABEL_PAGE,
                1, true, layer, false, false));
        lastLabelLayer = layer;
        return lastLabelWriter = writer;
    };

    public static void captureLabelDepth() {
        if (!ACTIVE.get(Stage.LABEL_TEXT.ordinal()).isEmpty() && isRecording()) {
            LABEL_DEPTH.capture(MinecraftClient.getInstance().getFramebuffer().getDepthAttachment());
        }
    }

    private static final Identifier GLYPHS = Identifier.of("phaze", "glyphs");

    public static final VertexConsumerProvider FADING_TEXT = layer -> buffer(new Key(VertexFormat.DrawMode.QUADS,
            VertexFormats.POSITION_TEXTURE_COLOR, GLYPHS, 1, false, layer, false, false));

    public static VertexConsumerProvider consumers(VertexConsumerProvider vanilla) { return isRecording() ? CONSUMERS : vanilla; }

    public static void draw() {
        if (!recording || IrisCompat.isShadowPass()) return;
        MinecraftClient client = MinecraftClient.getInstance();
        try (HudPassState ignored = HudPassState.capture()) {
            RenderSystem.outputColorTextureOverride = client.getFramebuffer().getColorAttachmentView();
            RenderSystem.outputDepthTextureOverride = client.getFramebuffer().getDepthAttachmentView();
            RenderSystem.getModelViewStack().set(VIEW);
            RenderSystem.setShaderFog(((vorga.phazeclient.mixins.GameRendererGuiAccessor) client.gameRenderer)
                    .phaze$getFogRenderer().getFogBuffer(net.minecraft.client.render.fog.FogRenderer.FogType.NONE));
            if (projectionBuffer == null) projectionBuffer = new RawProjectionMatrix("phaze/world overlay");
            RenderSystem.setProjectionMatrix(projectionBuffer.set(PROJECTION), ProjectionType.PERSPECTIVE);
            MatrixStack matrices = OVERLAY_MATRICES;
            matrices.push();
            try {
                matrices.loadIdentity();
                FTHelperRenderer.renderHighlight(matrices, camera, tickCounter);
                FTHelperRenderer.renderSnowballs(matrices, camera, tickCounter);
                HolyWorldHelperRenderer.render(matrices, camera, tickCounter);
                PredictionsRenderer.render(matrices, camera, tickCounter);
                vorga.phazeclient.implement.waypoints.WaypointRenderer.render(matrices, camera);
                drawSelf(client, matrices);
            } finally { matrices.pop(); }
            flush();
        } finally {
            recording = false;
            discardActive();
        }
    }

    private static void drawSelf(MinecraftClient client, MatrixStack matrices) {
        HitRange module = HitRange.getInstance();
        if (client.player == null || module == null || !module.isEnabled() || !module.showSelf.isValue()) return;
        var player = client.player;
        float delta = tickCounter.getTickProgress(false);
        SELF_STATE.x = MathHelper.lerp(delta, player.lastRenderX, player.getX());
        SELF_STATE.y = MathHelper.lerp(delta, player.lastRenderY, player.getY());
        SELF_STATE.z = MathHelper.lerp(delta, player.lastRenderZ, player.getZ());
        SELF_STATE.id = player.getId();
        SELF_STATE.playerName = player.getName();
        SELF_STATE.displayName = player.getDisplayName();
        SELF_STATE.sneaking = player.isInSneakingPose();
        matrices.push();
        try {
            matrices.translate(SELF_STATE.x - camera.x, SELF_STATE.y - camera.y, SELF_STATE.z - camera.z);
            HitRangeCircleRenderer.drawCircle(matrices, CONSUMERS, SELF_STATE);
        } finally { matrices.pop(); }
    }

    public static void queuePlayerCircle(PlayerEntityRenderState state) {
        if (!isRecording() || camera == null) return;
        PLAYER_MATRICES.push();
        try {
            PLAYER_MATRICES.translate(state.x - camera.x, state.y - camera.y, state.z - camera.z);
            HitRangeCircleRenderer.drawCircle(PLAYER_MATRICES, state, 0.0F);
        } finally { PLAYER_MATRICES.pop(); }
    }

    private static void forgetWriter() {
        lastLayer = null;
        lastWriter = null;
        lastLabelLayer = null;
        lastLabelWriter = null;
    }

    public static void flush() {
        forgetWriter();
        flush(Stage.SURFACES);
        flush(Stage.LINES);
        var depth = RenderSystem.outputDepthTextureOverride;
        try {
            RenderSystem.outputDepthTextureOverride = LABEL_DEPTH.forPass(depth);
            flush(Stage.BACKDROPS);
            flush(Stage.LABEL_TEXT);
        } finally {
            RenderSystem.outputDepthTextureOverride = depth;
            LABEL_DEPTH.beginFrame();
        }
        flush(Stage.GLYPHS);
    }

    private static void flush(Stage stage) {
        List<Batch> queue = ACTIVE.get(stage.ordinal());
        for (int i = 0; i < queue.size(); ++i) {
            Batch batch = queue.get(i);
            Key key = batch.activeKey;
            try (BuiltBuffer built = batch.end(key)) {
                if (built != null) drawBuffer(key, built);
            }
        }
        queue.clear();
    }

    private static void discardActive() {
        forgetWriter();
        for (int i = 0; i < ACTIVE.size(); i++) {
            List<Batch> queue = ACTIVE.get(i);
            try {
                for (int j = 0; j < queue.size(); j++) queue.get(j).discard();
            } finally { queue.clear(); }
        }
    }

    public static void drawBuffer(BuiltBuffer built, float width, boolean depth, Identifier texture) {
        drawBuffer(built, width, depth, texture, false, false);
    }

    public static void drawBuffer(BuiltBuffer built, float width, boolean depth, Identifier texture, boolean additive, boolean cull) {
        if (built == null) return;
        var parameters = built.getDrawParameters();
        drawBuffer(new Key(parameters.mode(), parameters.format(), texture, Math.max(1, width), depth, null, additive, cull), built);
    }

    private static void drawBuffer(Key key, BuiltBuffer built) {
        if (key.texture == BACKDROP) {
            NametagBatchRenderer.submit(built, key.depth);
        } else if (key.layer != null && !GLYPHS.equals(key.texture)) {
            GpuDraw.drawWithTextures(key.layer.getRenderPipeline(), built,
                    ((RenderLayerSetupAccessor) key.layer).phaze$getRenderSetup().resolveTextures(), RenderSystem.getModelViewMatrix());
        } else {
            Key pipelineKey = new Key(key.mode, key.format, key.texture == null ? null : TEXTURED,
                    1, key.depth, null, key.additive, key.cull);
            RenderPipeline pipeline = PIPELINES.computeIfAbsent(pipelineKey, WorldOverlayRenderer::pipeline);
            if (key.layer != null) {
                RenderSetup.Texture page = ((RenderLayerSetupAccessor) key.layer).phaze$getRenderSetup()
                        .resolveTextures().get("Sampler0");
                if (page != null) {
                    GpuDraw.drawWithTextures(pipeline, built, Map.of("Sampler0", page), RenderSystem.getModelViewMatrix());
                }
                return;
            }
            GpuDraw.draw(pipeline, built, "Sampler0", key.texture == null ? null
                    : MinecraftClient.getInstance().getTextureManager().getTexture(key.texture).getGlTextureView(),
                    FilterMode.LINEAR, RenderSystem.getModelViewMatrix());
        }
    }

    private static RenderPipeline pipeline(Key key) {
        String shader = key.format == VertexFormats.POSITION_TEXTURE_COLOR ? "position_tex_color"
                : key.format == VertexFormats.POSITION_COLOR_NORMAL_LINE_WIDTH ? "rendertype_lines" : "position_color";
        RenderPipeline.Builder builder = RenderPipeline.builder()
                .withLocation(Identifier.of("phaze", "pipeline/world_overlay_" + PIPELINES.size()))
                .withVertexShader(Identifier.of("minecraft", "core/" + shader))
                .withFragmentShader(Identifier.of("minecraft", "core/" + shader))
                .withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER)
                .withUniform("Projection", UniformType.UNIFORM_BUFFER)
                .withVertexFormat(key.format, key.mode)
                .withBlend(key.additive ? new BlendFunction(com.mojang.blaze3d.platform.SourceFactor.SRC_ALPHA,
                        com.mojang.blaze3d.platform.DestFactor.ONE) : BlendFunction.TRANSLUCENT)
                .withDepthTestFunction(key.depth ? DepthTestFunction.LEQUAL_DEPTH_TEST : DepthTestFunction.NO_DEPTH_TEST)
                .withDepthWrite(false).withCull(key.cull);
        if (key.texture != null) builder.withSampler("Sampler0");
        if (key.format == VertexFormats.POSITION_COLOR_NORMAL_LINE_WIDTH) {
            builder.withUniform("Fog", UniformType.UNIFORM_BUFFER).withUniform("Globals", UniformType.UNIFORM_BUFFER);
        } else if (key.depth && !key.isLines() && key.format == VertexFormats.POSITION_COLOR) {
            builder.withDepthBias(-1, -1);
        }
        return builder.build();
    }

    public static void clear() {
        forgetWriter();
        recording = false;
        camera = null;
        tickCounter = null;
        Throwable failure = null;
        try {
            for (Batch batch : BATCHES.values()) {
                try {
                    try { batch.discard(); } finally { batch.allocator.close(); }
                } catch (RuntimeException | Error problem) {
                    if (failure == null) failure = problem; else failure.addSuppressed(problem);
                }
            }
        } finally {
            for (List<Batch> queue : ACTIVE) queue.clear();
            BATCHES.clear();
            PIPELINES.clear();
            try { LABEL_DEPTH.close(); }
            catch (RuntimeException | Error problem) {
                if (failure == null) failure = problem; else failure.addSuppressed(problem);
            }
            RawProjectionMatrix owned = projectionBuffer;
            projectionBuffer = null;
            if (owned != null) {
                try { owned.close(); }
                catch (RuntimeException | Error problem) {
                    if (failure == null) failure = problem; else failure.addSuppressed(problem);
                }
            }
        }
        if (failure instanceof Error error) throw error;
        if (failure instanceof RuntimeException exception) throw exception;
    }

    private record Key(VertexFormat.DrawMode mode, VertexFormat format, Identifier texture, float width, boolean depth,
                       RenderLayer layer, boolean additive, boolean cull) {
        Stage stage() {
            if (texture == BACKDROP) return Stage.BACKDROPS;
            if (texture == LABEL_PAGE) return Stage.LABEL_TEXT;
            if (layer != null) return Stage.GLYPHS;
            return isLines() ? Stage.LINES : Stage.SURFACES;
        }
        boolean isLines() {
            return mode == VertexFormat.DrawMode.LINES
                    || mode == VertexFormat.DrawMode.DEBUG_LINES || mode == VertexFormat.DrawMode.DEBUG_LINE_STRIP;
        }
    }

    private static final class Batch {
        final BufferAllocator allocator = new BufferAllocator(4096);
        Key activeKey;
        BufferBuilder builder;
        long lastUsed;
        BuiltBuffer end(Key key) {
            BufferBuilder started = builder;
            builder = null;
            BuiltBuffer built = started.endNullable();
            try {
                if (built != null && key.texture != BACKDROP && key.mode == VertexFormat.DrawMode.QUADS && key.format == VertexFormats.POSITION_COLOR) {
                    built.sortQuads(allocator, VertexSorter.BY_DISTANCE);
                }
                return built;
            } catch (RuntimeException | Error failure) {
                if (built != null) built.close();
                throw failure;
            }
        }
        void discard() {
            builder = null;
            try (var pending = allocator.getAllocated()) {} finally { allocator.clear(); }
        }
    }
}
