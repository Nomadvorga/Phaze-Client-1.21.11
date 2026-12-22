package vorga.phazeclient.mixins;

import net.minecraft.client.render.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.util.BufferAllocator;
import net.minecraft.client.util.math.MatrixStack;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import vorga.phazeclient.implement.cosmetics.CosmeticsBatchWriter;
import vorga.phazeclient.implement.cosmetics.CosmeticsVertexData;

import java.nio.ByteOrder;

@Mixin(BufferBuilder.class)
public abstract class CosmeticsBufferBuilderMixin implements CosmeticsBatchWriter {
    @Shadow @Final private BufferAllocator allocator;
    @Shadow @Final private VertexFormat vertexFormat;
    @Shadow @Final private VertexFormat.DrawMode drawMode;
    @Shadow @Final private int vertexSizeByte;
    @Shadow private long vertexPointer;
    @Shadow private int vertexCount;
    @Shadow private int currentMask;
    @Shadow private void ensureBuilding() { throw new AssertionError(); }
    @Shadow private void endVertex() { throw new AssertionError(); }
    @Unique private static final boolean phaze$nativeLittleEndian = ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN;

    @Override public boolean phaze$writeCosmetics(float[] quads, MatrixStack.Entry transform, int light, int color) {
        if (!phaze$nativeLittleEndian || ((Object) this).getClass() != BufferBuilder.class
                || vertexFormat != VertexFormats.POSITION_COLOR_TEXTURE_OVERLAY_LIGHT_NORMAL
                || drawMode != VertexFormat.DrawMode.QUADS || vertexSizeByte != 36
                || quads.length == 0 || quads.length % 23 != 0) return false;
        ensureBuilding();
        endVertex();
        int vertices = Math.multiplyExact(quads.length / 23, 4);
        int bytes = Math.multiplyExact(vertices, 36);
        long target = allocator.allocate(bytes);
        CosmeticsVertexData.write(target, quads, transform, light, color);
        vertexCount += vertices;
        vertexPointer = target + bytes - 36L;
        currentMask = 0;
        return true;
    }
}
