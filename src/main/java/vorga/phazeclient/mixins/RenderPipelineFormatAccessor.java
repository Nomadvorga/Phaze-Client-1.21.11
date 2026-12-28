package vorga.phazeclient.mixins;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.VertexFormat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Declared layout for draws submitted after the world shader has finished. */
@Mixin(RenderPipeline.class)
public interface RenderPipelineFormatAccessor {
    @Accessor("vertexFormat") VertexFormat phaze$getDeclaredFormat();
}
