package vorga.phazeclient.implement.features.modules.world;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.ChunkPos;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ColorSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ValueSetting;
import vorga.phazeclient.api.system.logging.FailureNotice;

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

    public boolean tryRenderChunkBorders(VertexConsumerProvider consumers, double cameraX, double cameraY, double cameraZ) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.world == null || client.player == null) return false;
        try {
            Entity cameraEntity = client.getCameraEntity();
            ChunkPos chunk = (cameraEntity != null ? cameraEntity : client.player).getChunkPos();
            renderCustomChunkBorders(consumers, chunk, client.world.getBottomY(), client.world.getTopYInclusive() + 1,
                    cameraX, cameraY, cameraZ);
            return true;
        } catch (RuntimeException failure) {
            FailureNotice.CHUNK_BORDERS.warnOnce(failure);
            return false;
        }
    }

    // Coordinates are camera-relative. The world pass applies the view transform once at submission.
    void renderCustomChunkBorders(VertexConsumerProvider consumers, ChunkPos chunk, int bottomY, int topY,
                                  double cameraX, double cameraY, double cameraZ) {
        float x = (float) (chunk.getStartX() - cameraX);
        float z = (float) (chunk.getStartZ() - cameraZ);
        float minY = (float) (bottomY - cameraY);
        float maxY = (float) (topY - cameraY);
        boolean inner = innerEnabled.isValue();
        int outerArgb = outerEnabled.isValue() ? outerColor.getColor() : 0;
        int gridArgb = gridEnabled.isValue() ? gridColor.getColor() : 0;
        int innerArgb = inner ? innerColor.getColor() : 0;

        // Keep the outer lines at half opacity and skip fully transparent groups before requesting a buffer.
        int outerAlpha = (outerArgb >>> 24) / 2;
        if (outerAlpha != 0) {
            VertexConsumer lines = consumers.getBuffer(RenderLayers.lines());
            int color = (outerAlpha << 24) | (outerArgb & 0x00FFFFFF);
            float width = outerThickness.getValue();
            for (int dx = -16; dx <= 32; dx += 16) {
                for (int dz = -16; dz <= 32; dz += 16) {
                    if (inner && (dx == 0 || dx == 16) && (dz == 0 || dz == 16)) continue;
                    vertical(lines, x + dx, z + dz, minY, maxY, color, width);
                }
            }
        }
        if ((gridArgb >>> 24) != 0) {
            VertexConsumer lines = consumers.getBuffer(RenderLayers.lines());
            float width = gridThickness.getValue();
            int step = Math.max(1, (int) gridSize.getValue());
            for (int dx = step; dx < 16; dx += step) {
                vertical(lines, x + dx, z, minY, maxY, gridArgb, width);
                vertical(lines, x + dx, z + 16, minY, maxY, gridArgb, width);
            }
            for (int dz = step; dz < 16; dz += step) {
                vertical(lines, x, z + dz, minY, maxY, gridArgb, width);
                vertical(lines, x + 16, z + dz, minY, maxY, gridArgb, width);
            }
            for (int y = bottomY; y <= topY; y += step) {
                frame(lines, x, (float) (y - cameraY), z, gridArgb, width);
            }
        }
        if ((innerArgb >>> 24) != 0) {
            VertexConsumer lines = consumers.getBuffer(RenderLayers.lines());
            float width = innerThickness.getValue();
            for (int dx = 0; dx <= 16; dx += 16) {
                for (int dz = 0; dz <= 16; dz += 16) {
                    vertical(lines, x + dx, z + dz, minY, maxY, innerArgb, width);
                }
            }
            for (int y = bottomY; y <= topY; y += 16) {
                frame(lines, x, (float) (y - cameraY), z, innerArgb, width);
            }
        }
    }

    // All segments are axis-aligned. Supply their tangents directly without strip separators or normalization.
    private static void vertical(VertexConsumer lines, float x, float z, float minY, float maxY, int argb, float width) {
        lines.vertex(x, minY, z).color(argb).normal(0, 1, 0).lineWidth(width);
        lines.vertex(x, maxY, z).color(argb).normal(0, 1, 0).lineWidth(width);
    }

    private static void frame(VertexConsumer lines, float x, float y, float z, int argb, float width) {
        lines.vertex(x, y, z).color(argb).normal(0, 0, 1).lineWidth(width);
        lines.vertex(x, y, z + 16).color(argb).normal(0, 0, 1).lineWidth(width);
        lines.vertex(x, y, z + 16).color(argb).normal(1, 0, 0).lineWidth(width);
        lines.vertex(x + 16, y, z + 16).color(argb).normal(1, 0, 0).lineWidth(width);
        lines.vertex(x + 16, y, z + 16).color(argb).normal(0, 0, -1).lineWidth(width);
        lines.vertex(x + 16, y, z).color(argb).normal(0, 0, -1).lineWidth(width);
        lines.vertex(x + 16, y, z).color(argb).normal(-1, 0, 0).lineWidth(width);
        lines.vertex(x, y, z).color(argb).normal(-1, 0, 0).lineWidth(width);
    }
}
