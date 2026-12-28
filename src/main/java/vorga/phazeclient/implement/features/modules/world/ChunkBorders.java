package vorga.phazeclient.implement.features.modules.world;

import vorga.phazeclient.api.system.logging.FailureNotice;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.ChunkPos;
import org.joml.Matrix4f;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.setting.implement.ColorSetting;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ValueSetting;

public class ChunkBorders extends Module {
    private static final ChunkBorders INSTANCE = new ChunkBorders();

    public final ValueSetting gridSize = new ValueSetting("Grid Size", "Size of grid cells in blocks (1x1 to 5x5)")
            .range(1.0f, 5.0f).step(1.0f).setValue(1.0f);
    public final ValueSetting gridThickness = new ValueSetting("grid_thickness", "Line Thickness", "Thickness of chunk grid lines")
            .range(1.0f, 5.0f).step(1.0f).setValue(1.0f);
    public final ColorSetting gridColor = new ColorSetting("Grid Color", "Color of the chunk grid lines")
            .value(0xFFFFFF00);

    public final SectionSetting gridGroup = new SectionSetting("Grid");
    public final BooleanSetting gridEnabled = new BooleanSetting("Grid", "Enable chunk grid lines").setValue(true);

    public final ValueSetting innerThickness = new ValueSetting("inner_thickness", "Line Thickness", "Thickness of inner chunk corner lines")
            .range(1.0f, 5.0f).step(1.0f).setValue(1.0f);
    public final ColorSetting innerColor = new ColorSetting("Inner Chunk Corner Color", "Color of inner chunk corners and sub-chunk frames")
            .value(0xFF0000FF);

    public final SectionSetting innerCornersGroup = new SectionSetting("Inner Corners");
    public final BooleanSetting innerEnabled = new BooleanSetting("Inner Corners", "Enable inner chunk corners").setValue(true);

    public final ValueSetting outerThickness = new ValueSetting("outer_thickness", "Line Thickness", "Thickness of outer chunk corner lines")
            .range(1.0f, 5.0f).step(1.0f).setValue(5.0f);
    public final ColorSetting outerColor = new ColorSetting("Outer Chunk Corner Color", "Color of outer neighboring chunk corners")
            .value(0xFFFF0000);

    public final SectionSetting outerCornersGroup = new SectionSetting("Outer Corners");
    public final BooleanSetting outerEnabled = new BooleanSetting("Outer Corners", "Enable outer chunk corners").setValue(true);

    private ChunkBorders() {
        super("chunk_borders", "Toggle Chunk Borders", ModuleCategory.OTHER);
        gridThickness.setLocalizationKeys("control.chunk_borders.grid_thickness.name",
                "control.chunk_borders.grid_thickness.description");
        innerThickness.setLocalizationKeys("control.chunk_borders.inner_thickness.name",
                "control.chunk_borders.inner_thickness.description");
        outerThickness.setLocalizationKeys("control.chunk_borders.outer_thickness.name",
                "control.chunk_borders.outer_thickness.description");
        innerColor.setFullWidth(true);
        outerColor.setFullWidth(true);
        setup(
                gridGroup, gridEnabled, gridSize, gridThickness, gridColor,
                innerCornersGroup, innerEnabled, innerThickness, innerColor,
                outerCornersGroup, outerEnabled, outerThickness, outerColor
        );
    }

    public static ChunkBorders getInstance() {
        return INSTANCE;
    }

    @Override
    public String getDescription() {
        return "Customizable chunk boundaries with grid, inner corners, and outer corners";
    }

    @Override
    public String getIcon() {
        return "chunk_borders.png";
    }

    public void renderCustomChunkBorders(MatrixStack matrices, VertexConsumerProvider vertexConsumers, double cameraX, double cameraY, double cameraZ) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.world == null || client.player == null) return;

        try {
            Entity cameraEntity = client.getCameraEntity();
            if (cameraEntity == null) cameraEntity = client.player;

            float minY = (float) (client.world.getBottomY() - cameraY);
            float maxY = (float) ((client.world.getTopYInclusive() + 1) - cameraY);

            ChunkPos chunkPos = cameraEntity.getChunkPos();
            float minBlockX = (float) (chunkPos.getStartX() - cameraX);
            float minBlockZ = (float) (chunkPos.getStartZ() - cameraZ);

            Matrix4f posMatrix = matrices.peek().getPositionMatrix();

            if (outerEnabled.isValue()) {
                double thick = (double) outerThickness.getValue();
                VertexConsumer buf = new LineStripConsumer(vertexConsumers.getBuffer(RenderLayers.lines()), (float) thick);

                int col = outerColor.getColor();
                float r = ((col >> 16) & 0xFF) / 255.0f;
                float g = ((col >> 8) & 0xFF) / 255.0f;
                float b = (col & 0xFF) / 255.0f;
                float a = ((col >> 24) & 0xFF) / 255.0f;
                if (a <= 0.01f) a = 1.0f;
                float halfA = a * 0.5f;

                for (int x = -16; x <= 32; x += 16) {
                    for (int z = -16; z <= 32; z += 16) {
                        if (innerEnabled.isValue() && (x == 0 || x == 16) && (z == 0 || z == 16)) {
                            continue;
                        }
                        buf.vertex(posMatrix, minBlockX + x, minY, minBlockZ + z).color(r, g, b, 0.0f);
                        buf.vertex(posMatrix, minBlockX + x, minY, minBlockZ + z).color(r, g, b, halfA);
                        buf.vertex(posMatrix, minBlockX + x, maxY, minBlockZ + z).color(r, g, b, halfA);
                        buf.vertex(posMatrix, minBlockX + x, maxY, minBlockZ + z).color(r, g, b, 0.0f);
                    }
                }
            }

            if (gridEnabled.isValue()) {
                double thick = (double) gridThickness.getValue();
                VertexConsumer buf = new LineStripConsumer(vertexConsumers.getBuffer(RenderLayers.lines()), (float) thick);

                int col = gridColor.getColor();
                float r = ((col >> 16) & 0xFF) / 255.0f;
                float g = ((col >> 8) & 0xFF) / 255.0f;
                float b = (col & 0xFF) / 255.0f;
                float a = ((col >> 24) & 0xFF) / 255.0f;
                if (a <= 0.01f) a = 1.0f;

                int step = Math.max(1, (int) gridSize.getValue());

                for (int x = step; x < 16; x += step) {
                    buf.vertex(posMatrix, minBlockX + x, minY, minBlockZ).color(r, g, b, 0.0f);
                    buf.vertex(posMatrix, minBlockX + x, minY, minBlockZ).color(r, g, b, a);
                    buf.vertex(posMatrix, minBlockX + x, maxY, minBlockZ).color(r, g, b, a);
                    buf.vertex(posMatrix, minBlockX + x, maxY, minBlockZ).color(r, g, b, 0.0f);

                    buf.vertex(posMatrix, minBlockX + x, minY, minBlockZ + 16.0f).color(r, g, b, 0.0f);
                    buf.vertex(posMatrix, minBlockX + x, minY, minBlockZ + 16.0f).color(r, g, b, a);
                    buf.vertex(posMatrix, minBlockX + x, maxY, minBlockZ + 16.0f).color(r, g, b, a);
                    buf.vertex(posMatrix, minBlockX + x, maxY, minBlockZ + 16.0f).color(r, g, b, 0.0f);
                }

                for (int z = step; z < 16; z += step) {
                    buf.vertex(posMatrix, minBlockX, minY, minBlockZ + z).color(r, g, b, 0.0f);
                    buf.vertex(posMatrix, minBlockX, minY, minBlockZ + z).color(r, g, b, a);
                    buf.vertex(posMatrix, minBlockX, maxY, minBlockZ + z).color(r, g, b, a);
                    buf.vertex(posMatrix, minBlockX, maxY, minBlockZ + z).color(r, g, b, 0.0f);

                    buf.vertex(posMatrix, minBlockX + 16.0f, minY, minBlockZ + z).color(r, g, b, 0.0f);
                    buf.vertex(posMatrix, minBlockX + 16.0f, minY, minBlockZ + z).color(r, g, b, a);
                    buf.vertex(posMatrix, minBlockX + 16.0f, maxY, minBlockZ + z).color(r, g, b, a);
                    buf.vertex(posMatrix, minBlockX + 16.0f, maxY, minBlockZ + z).color(r, g, b, 0.0f);
                }

                int bottomY = client.world.getBottomY();
                int topY = client.world.getTopYInclusive() + 1;
                for (int y = bottomY; y <= topY; y += step) {
                    float relY = (float) (y - cameraY);
                    buf.vertex(posMatrix, minBlockX, relY, minBlockZ).color(r, g, b, 0.0f);
                    buf.vertex(posMatrix, minBlockX, relY, minBlockZ).color(r, g, b, a);
                    buf.vertex(posMatrix, minBlockX, relY, minBlockZ + 16.0f).color(r, g, b, a);
                    buf.vertex(posMatrix, minBlockX + 16.0f, relY, minBlockZ + 16.0f).color(r, g, b, a);
                    buf.vertex(posMatrix, minBlockX + 16.0f, relY, minBlockZ).color(r, g, b, a);
                    buf.vertex(posMatrix, minBlockX, relY, minBlockZ).color(r, g, b, a);
                    buf.vertex(posMatrix, minBlockX, relY, minBlockZ).color(r, g, b, 0.0f);
                }
            }

            if (innerEnabled.isValue()) {
                double thick = (double) innerThickness.getValue();
                VertexConsumer buf = new LineStripConsumer(vertexConsumers.getBuffer(RenderLayers.lines()), (float) thick);

                int col = innerColor.getColor();
                float r = ((col >> 16) & 0xFF) / 255.0f;
                float g = ((col >> 8) & 0xFF) / 255.0f;
                float b = (col & 0xFF) / 255.0f;
                float a = ((col >> 24) & 0xFF) / 255.0f;
                if (a <= 0.01f) a = 1.0f;

                for (int x = 0; x <= 16; x += 16) {
                    for (int z = 0; z <= 16; z += 16) {
                        buf.vertex(posMatrix, minBlockX + x, minY, minBlockZ + z).color(r, g, b, 0.0f);
                        buf.vertex(posMatrix, minBlockX + x, minY, minBlockZ + z).color(r, g, b, a);
                        buf.vertex(posMatrix, minBlockX + x, maxY, minBlockZ + z).color(r, g, b, a);
                        buf.vertex(posMatrix, minBlockX + x, maxY, minBlockZ + z).color(r, g, b, 0.0f);
                    }
                }

                int bottomY = client.world.getBottomY();
                int topY = client.world.getTopYInclusive() + 1;
                for (int y = bottomY; y <= topY; y += 16) {
                    float relY = (float) (y - cameraY);
                    buf.vertex(posMatrix, minBlockX, relY, minBlockZ).color(r, g, b, 0.0f);
                    buf.vertex(posMatrix, minBlockX, relY, minBlockZ).color(r, g, b, a);
                    buf.vertex(posMatrix, minBlockX, relY, minBlockZ + 16.0f).color(r, g, b, a);
                    buf.vertex(posMatrix, minBlockX + 16.0f, relY, minBlockZ + 16.0f).color(r, g, b, a);
                    buf.vertex(posMatrix, minBlockX + 16.0f, relY, minBlockZ).color(r, g, b, a);
                    buf.vertex(posMatrix, minBlockX, relY, minBlockZ).color(r, g, b, a);
                    buf.vertex(posMatrix, minBlockX, relY, minBlockZ).color(r, g, b, 0.0f);
                }
            }
        } catch (RuntimeException failure) {
            FailureNotice.CHUNK_BORDERS.warnOnce(failure);
        }
    }

    private static final class LineStripConsumer implements VertexConsumer {
        private final VertexConsumer delegate;
        private final float width;
        private boolean hasPrevious;
        private float x, y, z, previousX, previousY, previousZ;
        private int previousColor;

        private LineStripConsumer(VertexConsumer delegate, float width) {
            this.delegate = delegate;
            this.width = width;
        }

        @Override
        public VertexConsumer vertex(float x, float y, float z) {
            this.x = x;
            this.y = y;
            this.z = z;
            return this;
        }

        @Override
        public VertexConsumer color(int red, int green, int blue, int alpha) {
            return color((alpha << 24) | (red << 16) | (green << 8) | blue);
        }

        @Override
        public VertexConsumer color(int color) {
            float dx = x - previousX, dy = y - previousY, dz = z - previousZ;
            float lengthSquared = dx * dx + dy * dy + dz * dz;
            if (hasPrevious && lengthSquared > 0.0F && ((previousColor | color) >>> 24) != 0) {
                float inverseLength = 1.0F / (float) Math.sqrt(lengthSquared);
                float nx = dx * inverseLength, ny = dy * inverseLength, nz = dz * inverseLength;
                delegate.vertex(previousX, previousY, previousZ).color(previousColor)
                        .normal(nx, ny, nz).lineWidth(width);
                delegate.vertex(x, y, z).color(color).normal(nx, ny, nz).lineWidth(width);
            }
            previousX = x;
            previousY = y;
            previousZ = z;
            previousColor = color;
            hasPrevious = true;
            return this;
        }

        @Override public VertexConsumer texture(float u, float v) { return this; }
        @Override public VertexConsumer overlay(int u, int v) { return this; }
        @Override public VertexConsumer light(int u, int v) { return this; }
        @Override public VertexConsumer normal(float x, float y, float z) { return this; }
        @Override public VertexConsumer lineWidth(float width) { return this; }
    }
}
