package vorga.phazeclient.api.system.nametag;

import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.UniformType;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import vorga.phazeclient.api.system.draw.GpuDraw;
import vorga.phazeclient.api.system.render.WorldOverlayRenderer;
import vorga.phazeclient.api.system.shape.implement.Blur;

/** One late quad stream per vanilla visibility mode. Never retain a LabelCommand or its matrix. */
public final class NametagBatchRenderer {
    private static final Identifier SHADER = Identifier.of("phaze", "core/nametag_blur");
    private static final RenderPipeline NORMAL = pipeline(true);
    private static final RenderPipeline SEE_THROUGH = pipeline(false);

    private static final RenderPipeline PLAIN_NORMAL = plain(true);
    private static final RenderPipeline PLAIN_SEE_THROUGH = plain(false);

    private NametagBatchRenderer() {}

    private static RenderPipeline plain(boolean depth) {
        return RenderPipeline.builder()
                .withLocation(Identifier.of("phaze", depth ? "pipeline/label_depth" : "pipeline/label_visible"))
                .withVertexShader(Identifier.ofVanilla("core/position_color"))
                .withFragmentShader(Identifier.ofVanilla("core/position_color"))
                .withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER)
                .withUniform("Projection", UniformType.UNIFORM_BUFFER)
                .withVertexFormat(VertexFormats.POSITION_COLOR, VertexFormat.DrawMode.QUADS)
                .withBlend(BlendFunction.TRANSLUCENT)
                .withDepthTestFunction(depth ? DepthTestFunction.LEQUAL_DEPTH_TEST : DepthTestFunction.NO_DEPTH_TEST)
                .withDepthWrite(false).withCull(false).build();
    }

    private static RenderPipeline pipeline(boolean depth) {
        return RenderPipeline.builder()
                .withLocation(Identifier.of("phaze", depth ? "pipeline/nametag_depth" : "pipeline/nametag_visible"))
                .withVertexShader(SHADER).withFragmentShader(SHADER)
                .withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER)
                .withUniform("Projection", UniformType.UNIFORM_BUFFER)
                .withSampler("Sampler0")
                .withVertexFormat(VertexFormats.POSITION_TEXTURE_COLOR, VertexFormat.DrawMode.QUADS)
                .withBlend(BlendFunction.TRANSLUCENT)
                .withDepthTestFunction(depth ? DepthTestFunction.LEQUAL_DEPTH_TEST : DepthTestFunction.NO_DEPTH_TEST)
                .withDepthWrite(false).withCull(false).build();
    }

    public static float fade(double distanceSquared) {
        if (distanceSquared <= 24 * 24) return 1;
        if (!(distanceSquared < 30 * 30)) return 0;
        float t = ((float) Math.sqrt(distanceSquared) - 24) / 6;
        return 1 - t * t * (3 - 2 * t);
    }

    /** The second pass of a vanilla pair has opaque white text and no background. */
    public static boolean ownsBackground(boolean through, int commandColor, int commandBackground) {
        return through || commandColor != 0xFFFFFFFF || commandBackground != 0;
    }

    public static VertexConsumerProvider capture(int tint, float setting, float fade, boolean depth) {
        if (!(setting > 0 && fade > 0)) {
            return new Background(WorldOverlayRenderer.plainLabelBuffer(depth), tint, 0, 0);
        }
        float speed = Blur.INSTANCE.getPlayerSpeed(MinecraftClient.getInstance());
        float radius = 4 * MathHelper.clamp(0.35F + setting * 0.1F, 0.35F, 4.2F) * fade;
        if (speed > 20) radius *= Math.max(0.3F, 20 / speed);
        return new Background(WorldOverlayRenderer.nametagBuffer(depth), tint, Blur.INSTANCE.labelKernelStep(radius), fade);
    }

    /**
     * Drawer.draw starts with one background quad. A font renderer may keep the same atlas
     * writer for glyphs and decorations. Limit capture by vertex count, not buffer requests,
     * and keep the native fractional bounds and depth bias. Each draw owns a fresh adapter.
     */
    private static final class Background implements VertexConsumerProvider, VertexConsumer {
        private final BufferBuilder target;
        private final int tint;
        private final float radius, fade;
        private RenderLayer firstLayer;
        private int remaining = 4;
        private VertexConsumer glyphs;

        Background(BufferBuilder target, int tint, float radius, float fade) {
            this.target = target;
            this.tint = tint;
            this.radius = radius;
            this.fade = fade;
        }

        @Override public VertexConsumer getBuffer(RenderLayer layer) {
            if (firstLayer != null) return WorldOverlayRenderer.LABELS.getBuffer(layer);
            firstLayer = layer;
            return this;
        }

        @Override public VertexConsumer vertex(float x, float y, float z) {
            if (remaining == 0) {
                // Switch at the fifth position, after all attributes of the fourth vertex.
                if (glyphs == null) glyphs = WorldOverlayRenderer.LABELS.getBuffer(firstLayer);
                return glyphs.vertex(x, y, z);
            }
            remaining--;
            if (radius > 0) target.vertex(x, y, z).texture(radius, fade).color(tint);
            else target.vertex(x, y, z).color(tint);
            return this;
        }

        // The blur material replaces the font atlas, vertex tint and lightmap on this quad only.
        @Override public VertexConsumer texture(float u, float v) {
            return glyphs == null ? this : glyphs.texture(u, v);
        }
        @Override public VertexConsumer color(int color) {
            return glyphs == null ? this : glyphs.color(color);
        }
        @Override public VertexConsumer color(int r, int g, int b, int a) {
            return glyphs == null ? this : glyphs.color(r, g, b, a);
        }
        @Override public VertexConsumer overlay(int u, int v) {
            return glyphs == null ? this : glyphs.overlay(u, v);
        }
        @Override public VertexConsumer light(int u, int v) {
            return glyphs == null ? this : glyphs.light(u, v);
        }
        @Override public VertexConsumer normal(float x, float y, float z) {
            return glyphs == null ? this : glyphs.normal(x, y, z);
        }
        @Override public VertexConsumer lineWidth(float width) {
            return glyphs == null ? this : glyphs.lineWidth(width);
        }
    }

    /** The overlay owns and closes built. Both depth variants use the same pre-label snapshot. */
    public static void submit(BuiltBuffer built, boolean depth) {
        if (built.getDrawParameters().format() == VertexFormats.POSITION_COLOR) {
            GpuDraw.draw(depth ? PLAIN_NORMAL : PLAIN_SEE_THROUGH, built, null, null,
                    FilterMode.NEAREST, RenderSystem.getModelViewMatrix());
            return;
        }
        var source = Blur.INSTANCE.nametagInput(MinecraftClient.getInstance());
        GpuDraw.draw(depth ? NORMAL : SEE_THROUGH, built, "Sampler0", source,
                FilterMode.LINEAR, RenderSystem.getModelViewMatrix());
    }
}
