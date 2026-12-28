package vorga.phazeclient.implement.features.modules.world;

import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.Frustum;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.render.state.OutlineRenderState;
import net.minecraft.client.render.state.WorldRenderState;
import net.minecraft.client.util.BufferAllocator;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.util.shape.VoxelShapes;
import net.minecraft.world.debug.DebugDataStore;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vorga.phazeclient.api.system.render.WorldOverlayRenderer;
import vorga.phazeclient.mixins.ChunkBorderDebugRendererMixin;
import vorga.phazeclient.mixins.WorldRendererBlockOutlineMixin;

import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public final class WorldDebugOverlayChecks {
    private static final VertexFormat LINES = VertexFormats.POSITION_COLOR_NORMAL_LINE_WIDTH;
    private static int checks;

    public static void main(String[] args) throws Exception {
        net.minecraft.SharedConstants.createGameVersion();
        net.minecraft.Bootstrap.initialize();
        chunkLines();
        chunkLayer();
        vanillaFallback();
        blockFill();
        System.out.println("WorldDebugOverlayChecks: " + checks + " checks passed");
    }

    private static void chunkLines() {
        ChunkBorders module = ChunkBorders.getInstance();
        ChunkPos chunk = new ChunkPos(1_250_000, -1_250_000);
        module.gridColor.setColor(0x00FFFFFF);
        module.outerColor.setColor(0x00FFFFFF);
        module.innerColor.setColor(0x00FFFFFF);
        module.renderCustomChunkBorders(layer -> { throw new AssertionError("invisible group requested a buffer"); },
                chunk, -16, 0, 0, 0, 0);

        module.gridColor.setColor(0x01FFFFFF);
        module.outerColor.setColor(0x80FF0000);
        module.innerColor.setColor(0x020000FF);
        module.gridSize.setValue(4);
        module.gridThickness.setValue(3);
        try (BufferAllocator allocator = new BufferAllocator(8192)) {
            BufferBuilder lines = new BufferBuilder(allocator, VertexFormat.DrawMode.LINES, LINES);
            module.renderCustomChunkBorders(layer -> lines, chunk, -16, 0,
                    20_000_000.25, -7.5, -19_999_999.5);
            try (BuiltBuffer built = lines.end()) {
                // 12 external corners, 12 grid columns + 5 rings, 4 internal corners + 2 rings.
                int count = built.getDrawParameters().vertexCount();
                check(count == 4 * (12 + 32 + 12), "no strip connectors or duplicate corner columns");
                ByteBuffer data = built.getBuffer().order(ByteOrder.nativeOrder());
                int stride = LINES.getVertexSize();
                check(data.getFloat(0) == -16.25F && data.getFloat(4) == -8.5F && data.getFloat(8) == -16.5F,
                        "large world coordinates are reduced to camera space before float conversion");
                int normal = LINES.getOffset(VertexFormatElement.NORMAL);
                int alpha = LINES.getOffset(VertexFormatElement.COLOR) + 3;
                int width = LINES.getOffset(VertexFormatElement.LINE_WIDTH);
                for (int i = 0; i < count; i++) {
                    int base = i * stride;
                    int segment = i / 4;
                    int expectedAlpha = segment < 12 ? 64 : segment < 44 ? 1 : 2;
                    float expectedWidth = segment < 12 ? 5 : segment < 44 ? 3 : 1;
                    check((data.get(base + alpha) & 255) == expectedAlpha, "line opacity preserved");
                    check(data.getFloat(base + width) == expectedWidth, "group line width");
                    int first = segment * 4 * stride;
                    for (int axis = 0; axis < 3; axis++) {
                        float delta = data.getFloat(first + 2 * stride + 4 * axis) - data.getFloat(first + 4 * axis);
                        check(data.get(base + normal + axis) == Math.signum(delta) * 127, "signed line tangent");
                    }
                }
            }
        }
    }

    private static void chunkLayer() {
        try {
            WorldOverlayRenderer.beginFrame(new Matrix4f(), new Matrix4f(), new Camera(), RenderTickCounter.ONE);
            VertexConsumer lines = WorldOverlayRenderer.CONSUMERS.getBuffer(RenderLayers.lines());
            check(lines == WorldOverlayRenderer.buffer(VertexFormat.DrawMode.LINES, LINES, 1, true),
                    "chunk borders join the depth-tested line stream before label backdrops");
        } finally {
            WorldOverlayRenderer.clear();
        }
    }

    private static void vanillaFallback() throws Exception {
        ChunkBorders.getInstance().setStateSilent(true);
        BlockOverlay.getInstance().setStateSilent(true);
        WorldOverlayRenderer.clear();
        Method chunks = ChunkBorderDebugRendererMixin.class.getDeclaredMethod("phaze$overrideChunkBorderRenderer",
                double.class, double.class, double.class, DebugDataStore.class, Frustum.class, float.class, CallbackInfo.class);
        chunks.setAccessible(true);
        CallbackInfo callback = new CallbackInfo("render", true);
        chunks.invoke(new ChunkBorderDebugRendererMixin() {}, 0d, 0d, 0d, null, null, 0f, callback);
        check(!callback.isCancelled(), "vanilla chunk borders remain available outside a world overlay frame");
        Method edges = WorldRendererBlockOutlineMixin.class.getDeclaredMethod("phaze$bufferOutline",
                MatrixStack.class, VertexConsumer.class, VoxelShape.class, double.class, double.class, double.class,
                int.class, float.class);
        edges.setAccessible(true);
        try (BufferAllocator allocator = new BufferAllocator(4096)) {
            BufferBuilder lines = new BufferBuilder(allocator, VertexFormat.DrawMode.LINES, LINES);
            edges.invoke(new WorldRendererBlockOutlineMixin() {}, new MatrixStack(), lines, VoxelShapes.fullCube(),
                    0d, 0d, 0d, -1, 1f);
            try (BuiltBuffer result = lines.end()) {
                check(result.getDrawParameters().vertexCount() == 48, "vanilla fallback emits all twelve edges");
            }
        }
    }

    private static void blockFill() throws Exception {
        BlockOverlay module = BlockOverlay.getInstance();
        module.setStateSilent(true);
        module.style.setSelected("Filled");
        Method fill = WorldRendererBlockOutlineMixin.class.getDeclaredMethod("phaze$drawFill",
                VertexConsumerProvider.Immediate.class, MatrixStack.class, boolean.class, WorldRenderState.class, CallbackInfo.class);
        fill.setAccessible(true);
        WorldRendererBlockOutlineMixin hook = new WorldRendererBlockOutlineMixin() {};
        WorldRenderState world = new WorldRenderState();
        world.cameraRenderState.pos = new Vec3d(20_000_000.5, 64.25, -19_999_999.25);
        for (boolean translucent : new boolean[]{false, true}) {
            for (int alpha : new int[]{0, 2, 255}) {
                module.fillColor.setColor((alpha << 24) | 0x123456);
                try {
                    WorldOverlayRenderer.beginFrame(new Matrix4f(), new Matrix4f(), new Camera(), RenderTickCounter.ONE);
                    world.outlineRenderState = null;
                    fill.invoke(hook, null, null, translucent, world, null);
                    world.outlineRenderState = new OutlineRenderState(new BlockPos(20_000_000, 64, -20_000_000),
                            translucent, false, VoxelShapes.cuboid(0, 0, 0, 0.5, 1, 1));
                    fill.invoke(hook, null, null, !translucent, world, null);
                    fill.invoke(hook, null, null, translucent, world, null);
                    BufferBuilder faces = WorldOverlayRenderer.buffer(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR, 1, true);
                    try (BuiltBuffer built = faces.endNullable()) {
                        if (alpha == 0) {
                            check(built == null, "transparent fill emits no faces");
                            continue;
                        }
                        check(built != null && built.getDrawParameters().vertexCount() == 24,
                                "only the matching vanilla pass emits a fill");
                        ByteBuffer data = built.getBuffer().order(ByteOrder.nativeOrder());
                        int stride = VertexFormats.POSITION_COLOR.getVertexSize();
                        int alphaOffset = VertexFormats.POSITION_COLOR.getOffset(VertexFormatElement.COLOR) + 3;
                        for (int i = 0; i < 24; i++) {
                            int base = i * stride;
                            float x = data.getFloat(base), y = data.getFloat(base + 4), z = data.getFloat(base + 8);
                            check((x == -0.5F || x == 0) && (y == -0.25F || y == 0.75F) && (z == -0.75F || z == 0.25F),
                                    "fill uses the extracted partial block and camera snapshot");
                            check((data.get(base + alphaOffset) & 255) == alpha, "block fill alpha preserved");
                        }
                    }
                } finally {
                    WorldOverlayRenderer.clear();
                }
            }
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }
}
