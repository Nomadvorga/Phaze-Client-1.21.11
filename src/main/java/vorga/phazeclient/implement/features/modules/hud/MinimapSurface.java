package vorga.phazeclient.implement.features.modules.hud;

import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import net.minecraft.client.gui.ScreenRect;
import net.minecraft.client.gui.render.state.SimpleGuiElementRenderState;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.texture.TextureSetup;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.block.MapColor;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ColorHelper;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.Heightmap;
import net.minecraft.world.chunk.ChunkStatus;
import net.minecraft.world.chunk.WorldChunk;
import org.joml.Matrix3x2f;

import java.lang.ref.WeakReference;
import java.util.Arrays;

/** Small rolling cache of the top surfaces of client-loaded chunks, owned by the client thread. */
final class MinimapSurface {
    private static final Identifier TEXTURE = Identifier.of("phaze", "dynamic/minimap");
    private static final int UNKNOWN = 0xFF151821;
    private static final int SIDE = 512;
    // Spare chunks hide the update boundary during fast travel, including diagonal turns.
    private static final int LOOKAHEAD = 2;
    private static final int MAX_NEW = 24;
    private static final int PREFETCH_PER_TICK = 4;
    private static final long SAMPLE_NANOS = 1_100_000L;
    private final Tile[] tiles = new Tile[32 * 32];
    private final int[] dirty = new int[32];
    private final BlockPos.Mutable cursor = new BlockPos.Mutable();
    private WeakReference<ClientWorld> worldRef = new WeakReference<>(null);
    private NativeImageBackedTexture texture;
    private int tick, centerX, centerZ, coverage, refreshCursor;
    private double previousX, previousZ;
    private boolean pending;

    /** Map coordinates are relative to the centre. Screen Y points towards positive world Z at zero rotation. */
    record View(int width, int height, double x, double z, double zoom, double cos, double sin,
                boolean circle, int border, int color) {
        double projectX(double dx, double dz) { return (dx * cos - dz * sin) * zoom; }
        double projectY(double dx, double dz) { return (dx * sin + dz * cos) * zoom; }
        // Coarse tick filter only. Leave a chunk for interpolation and panning before the next tick.
        double markerRangeSquared() {
            double radius = (circle ? width : Math.hypot(width, height)) / (2 * zoom) + 16;
            return radius * radius;
        }
        double extent(double dx, double dy, double inset) {
            double rx = Math.max(1, width * .5 - inset), ry = Math.max(1, height * .5 - inset);
            return circle ? Math.hypot(dx, dy) / rx : Math.max(Math.abs(dx) / rx, Math.abs(dy) / ry);
        }
    }

    // Alternate sides of each square so a partially loaded ring does not sweep from top to bottom.
    private static final int[] ORDER = buildOrder();

    private static int[] buildOrder() {
        int[] order = new int[31 * 31];
        int n = 1;
        for (int r = 1; r <= 15; r++) {
            for (int k = 0; k < 2 * r; k++) {
                int d = (k & 1) == 0 ? k / 2 : -(k + 1) / 2;
                order[n++] = (d << 16) | (r & 65535);
                order[n++] = (-d << 16) | (-r & 65535);
                order[n++] = (r << 16) | (-d & 65535);
                order[n++] = (-r << 16) | (d & 65535);
            }
        }
        return order;
    }

    private static final class Tile {
        final int[] colors = new int[256];
        int x, z, updated;
        boolean ready;
    }

    private static int index(int x, int z) { return (z & 31) * 32 + (x & 31); }

    void reset(MinecraftClient client) {
        boolean resident = texture != null;
        texture = null;
        worldRef.clear();
        Arrays.fill(tiles, null);
        Arrays.fill(dirty, 0);
        pending = false;
        tick = centerX = centerZ = coverage = refreshCursor = 0;
        previousX = previousZ = 0;
        if (resident) client.getTextureManager().destroyTexture(TEXTURE);
    }

    private static int radius(View view) {
        double span = view.circle ? view.width : Math.hypot(view.width, view.height);
        // The 384-wide full map is always north-up.
        if (view.width == 384) span = view.width;
        return (int) Math.ceil(span / (32 * view.zoom));
    }

    void update(MinecraftClient client, View view) {
        ClientWorld world = client.world;
        if (worldRef.get() != world) {
            reset(client);
            worldRef = new WeakReference<>(world);
        }
        if (world == null) return;
        if (texture == null) {
            texture = new NativeImageBackedTexture(() -> "Phaze terrain", SIDE, SIDE, false);
            texture.getImage().fillRect(0, 0, SIDE, SIDE, UNKNOWN);
            client.getTextureManager().registerTexture(TEXTURE, texture);
            texture.upload();
        }
        tick++;
        int lastX = centerX, lastZ = centerZ;
        centerX = MathHelper.floor(view.x) >> 4;
        centerZ = MathHelper.floor(view.z) >> 4;
        int range = radius(view);
        int visibleSide = 2 * range + 1;
        coverage = Math.min(15, range + LOOKAHEAD);
        double mx = view.x - previousX, mz = view.z - previousZ;
        boolean fast = mx * mx + mz * mz > .25;
        previousX = view.x;
        previousZ = view.z;
        long deadline = System.nanoTime() + SAMPLE_NANOS;
        int sampled = 0;
        // Fill holes before touching old tiles. Invalidate aliased slots even after the budget runs out.
        int side = coverage * 2 + 1;
        int forwardX = Integer.compare(centerX, lastX), forwardZ = Integer.compare(centerZ, lastZ);
        for (int i = 0; i < side * side; i++) {
            int offset = ORDER[i];
            int dx = offset >> 16, dz = (short) offset;
            // Visit the leading edge first when crossing a chunk boundary.
            int x = centerX + (forwardX != 0 ? forwardX * dz : dx);
            int z = centerZ + (forwardX != 0 ? dx : forwardZ < 0 ? -dz : dz);
            int slot = index(x, z);
            Tile tile = tiles[slot];
            if (tile != null && tile.ready && (tile.x != x || tile.z != z)) clear(tile);
            // Spread the off-screen strip over several ticks instead of sampling it all at once.
            if (sampled >= MAX_NEW || (i >= visibleSide * visibleSide && sampled >= PREFETCH_PER_TICK)) continue;
            WorldChunk chunk = world.getChunkManager().getChunk(x, z, ChunkStatus.FULL, false);
            if (chunk == null) {
                if (tile != null && tile.ready) clear(tile);
            } else if (tile == null || !tile.ready) {
                if (tile == null) tiles[slot] = tile = new Tile();
                sample(world, chunk, tile, x, z);
                if (++sampled >= 2 && System.nanoTime() >= deadline) sampled = MAX_NEW;
            }
        }
        // Keep refreshing visible terrain while the lookahead fills. Only revisit blocks in the
        // current viewport's bounding square, even when the atlas covers a wider rotation.
        if (sampled >= MAX_NEW || (fast && (sampled > 0 || (tick & 1) != 0))) return;
        double sin = Math.abs(view.sin), cos = Math.abs(view.cos);
        double span = view.circle ? view.width : Math.max(view.width * cos + view.height * sin,
                view.height * cos + view.width * sin);
        int radius = (int) Math.ceil(span / (32 * view.zoom));
        int diameter = radius * 2 + 1, count = diameter * diameter;
        int refresh = fast ? 1 : Math.min(4, MAX_NEW - sampled);
        for (int i = 0; i < count && refresh > 0; i++) {
            // 37 is coprime to all supported diameters. Resume where the last pass stopped.
            refreshCursor = (refreshCursor + 37) % count;
            int dx = refreshCursor % diameter - radius, dz = refreshCursor / diameter - radius;
            int x = centerX + dx, z = centerZ + dz;
            Tile tile = tiles[index(x, z)];
            if (tile == null || !tile.ready || tick - tile.updated < 8 + (dx * dx + dz * dz) / 2) continue;
            if (System.nanoTime() >= deadline) break;
            WorldChunk chunk = world.getChunkManager().getChunk(x, z, ChunkStatus.FULL, false);
            if (chunk != null) sample(world, chunk, tile, x, z);
            refresh--;
        }
    }

    private void clear(Tile tile) {
        tile.ready = false;
        texture.getImage().fillRect((tile.x & 31) << 4, (tile.z & 31) << 4, 16, 16, UNKNOWN);
        markDirty(tile.x, tile.z);
    }

    private void markDirty(int x, int z) {
        dirty[z & 31] |= 1 << (x & 31);
        pending = true;
    }

    private void sample(ClientWorld world, WorldChunk chunk, Tile tile, int cx, int cz) {
        boolean changed = !tile.ready;
        tile.x = cx;
        tile.z = cz;
        tile.updated = tick;
        tile.ready = true;
        int bottom = world.getBottomY();
        WorldChunk north = world.getChunkManager().getChunk(cx, cz - 1, ChunkStatus.FULL, false);
        for (int x = cx << 4; x < (cx << 4) + 16; x++) {
            int last = north == null ? chunk.sampleHeightmap(Heightmap.Type.MOTION_BLOCKING, x, 0)
                    : north.sampleHeightmap(Heightmap.Type.MOTION_BLOCKING, x, 15);
            for (int z = cz << 4; z < (cz << 4) + 16; z++) {
                int y = chunk.sampleHeightmap(Heightmap.Type.MOTION_BLOCKING, x, z);
                int offset = (z & 15) * 16 + (x & 15);
                int color = y < bottom ? UNKNOWN : terrain(world, chunk, x, y, z, bottom, y - last);
                changed |= tile.colors[offset] != color;
                tile.colors[offset] = color;
                last = y;
            }
        }
        if (!changed) return;
        int left = (cx & 31) << 4, top = (cz & 31) << 4;
        NativeImage image = texture.getImage();
        for (int i = 0; i < 256; i++) image.setColorArgb(left + (i & 15), top + (i >> 4), tile.colors[i]);
        markDirty(cx, cz);
    }

    private int terrain(ClientWorld world, WorldChunk chunk, int x, int y, int z, int bottom, int slope) {
        int surfaceY = y;
        var section = chunk.getSection(chunk.getSectionIndex(y));
        var state = section.getBlockState(x & 15, y & 15, z & 15);
        MapColor surface = state.getMapColor(world, cursor.set(x, y, z));
        int water = 0, tint = 0;
        // Read the column directly. The client need not have the ocean-floor heightmap.
        while (true) {
            if (state.getFluidState().isIn(FluidTags.WATER)) {
                if (water++ == 0) tint = section.getBiome((x & 15) >> 2, (y & 15) >> 2, (z & 15) >> 2).value().getWaterColor();
            } else if (surface != MapColor.CLEAR) break;
            if (y <= bottom || surfaceY - y >= 24) break;
            if ((--y & 15) == 15) section = chunk.getSection(chunk.getSectionIndex(y));
            state = section.getBlockState(x & 15, y & 15, z & 15);
            surface = state.getMapColor(world, cursor.set(x, y, z));
        }
        if (water > 0) {
            int deep = ColorHelper.lerp(.46f, tint | 0xFF000000, 0xFF193762);
            int bed = surface == MapColor.CLEAR || surface == MapColor.WATER_BLUE ? deep : surface.color | 0xFF000000;
            int shallow = ColorHelper.lerp(.47f, bed, tint | 0xFF000000);
            return ColorHelper.lerp(water / (water + 5f), shallow, deep);
        }
        if (surface == MapColor.CLEAR) return UNKNOWN;
        int rgb = surface.color;
        if (surface == MapColor.PALE_GREEN || surface == MapColor.DARK_GREEN) {
            var biome = section.getBiome((x & 15) >> 2, (y & 15) >> 2, (z & 15) >> 2).value();
            rgb = surface == MapColor.PALE_GREEN ? biome.getGrassColorAt(x, z) : biome.getFoliageColor();
        }
        int light = 222 + MathHelper.clamp(slope * 18, -54, 33);
        return ColorHelper.lerp(light / 255f, 0xFF000000, 0xFF000000 | rgb);
    }

    private void uploadChanges() {
        if (!pending) return;
        var encoder = RenderSystem.getDevice().createCommandEncoder();
        for (int row = 0; row < dirty.length; row++) {
            int bits = dirty[row];
            while (bits != 0) {
                int first = Integer.numberOfTrailingZeros(bits);
                int length = Integer.numberOfTrailingZeros(~(bits >>> first));
                int x = first * 16, y = row * 16;
                encoder.writeToTexture(texture.getGlTexture(), texture.getImage(), 0, 0, x, y, length * 16, 16, x, y);
                bits &= ~((-1 >>> (32 - length)) << first);
            }
            dirty[row] = 0;
        }
        pending = false;
    }

    void draw(DrawContext context, MinecraftClient client, View view) {
        if (worldRef.get() != client.world || texture == null) return;
        int range = radius(view);
        // A teleport or a full-map pan can happen between client ticks. Never sample an aliased slot.
        if (Math.abs((MathHelper.floor(view.x) >> 4) - centerX) + range > coverage
                || Math.abs((MathHelper.floor(view.z) >> 4) - centerZ) + range > coverage) update(client, view);
        var pose = new Matrix3x2f(context.getMatrices());
        var box = new ScreenRect(0, 0, view.width, view.height).transformEachVertex(pose);
        var clip = context.scissorStack.peekLast();
        if (clip != null && (box = clip.intersection(box)) == null) return;
        uploadChanges();
        var atlas = TextureSetup.of(texture.getGlTextureView(), RenderSystem.getSamplerCache().getRepeated(FilterMode.LINEAR));
        context.state.addSimpleElement(new Layer(pose, clip, box, atlas, view, view.width / 2, view.height / 2,
                view.color, view.circle, view.border));
    }

    static void symbol(DrawContext context, float radius, int color, boolean triangle) {
        // Leave room for edge coverage when the symbol falls between screen pixels.
        int half = MathHelper.ceil(radius) + 1;
        var pose = new Matrix3x2f(context.getMatrices());
        var clip = context.scissorStack.peekLast();
        var box = new ScreenRect(-half, -half, half * 2, half * 2).transformEachVertex(pose);
        if (clip != null && (box = clip.intersection(box)) == null) return;
        context.state.addSimpleElement(new Layer(pose, clip, box, TextureSetup.empty(), null, half, half,
                color, !triangle, Math.round(radius * 100)));
    }

    // Reuse the two short-pair attributes for local coordinates and shape parameters.
    private static final VertexFormat FORMAT = VertexFormat.builder()
            .add("Position", VertexFormatElement.POSITION).add("Color", VertexFormatElement.COLOR)
            .add("UV0", VertexFormatElement.UV0).add("UV1", VertexFormatElement.UV1)
            .add("UV2", VertexFormatElement.UV2).build();
    private static final RenderPipeline TERRAIN = pipeline(true), SYMBOL = pipeline(false);

    private static RenderPipeline pipeline(boolean terrain) {
        var shader = Identifier.of("phaze", "core/minimap");
        var builder = RenderPipeline.builder(RenderPipelines.TRANSFORMS_AND_PROJECTION_SNIPPET)
                .withLocation(Identifier.of("phaze", terrain ? "pipeline/minimap" : "pipeline/minimap_symbol"))
                .withVertexShader(shader).withFragmentShader(shader)
                .withVertexFormat(FORMAT, VertexFormat.DrawMode.QUADS).withBlend(BlendFunction.TRANSLUCENT)
                .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST).withDepthWrite(false).withCull(false);
        if (terrain) builder.withShaderDefine("TERRAIN_MAP").withSampler("Sampler0");
        return builder.build();
    }

    // A single quad for either map shape, including the rim, or for a marker.
    private record Layer(Matrix3x2f pose, ScreenRect scissorArea, ScreenRect bounds, TextureSetup textureSetup,
                         View view, int halfW, int halfH, int color, boolean circle, int borderOrRadius)
            implements SimpleGuiElementRenderState {
        @Override public RenderPipeline pipeline() { return view == null ? SYMBOL : TERRAIN; }

        @Override public void setupVertices(VertexConsumer out) {
            vertex(out, halfW, halfH);
            vertex(out, halfW, -halfH);
            vertex(out, -halfW, -halfH);
            vertex(out, -halfW, halfH);
        }

        private void vertex(VertexConsumer out, int x, int y) {
            float u = 0, v = 0;
            if (view != null) {
                // Keep the rolling atlas fixed in world space, even across its wrap boundary.
                u = (float) ((view.x % SIDE + (x * view.cos + y * view.sin) / view.zoom) / SIDE);
                v = (float) ((view.z % SIDE + (y * view.cos - x * view.sin) / view.zoom) / SIDE);
                out.vertex(pose, x + halfW, y + halfH);
            } else out.vertex(pose, x, y);
            out.color(color).texture(u, v).overlay(x, y).light(circle ? 1 : 0, borderOrRadius);
        }
    }
}
