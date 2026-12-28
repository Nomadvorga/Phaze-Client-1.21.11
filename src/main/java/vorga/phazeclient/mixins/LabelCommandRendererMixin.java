package vorga.phazeclient.mixins;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.render.command.LabelCommandRenderer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.text.Text;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.render.command.OrderedRenderCommandQueueImpl;
import vorga.phazeclient.implement.features.modules.hud.NametagHud;
import vorga.phazeclient.base.util.PhazeBadgeUtil;
import vorga.phazeclient.api.system.nametag.NametagBatchRenderer;
import vorga.phazeclient.api.system.render.WorldOverlayRenderer;

@Mixin(LabelCommandRenderer.class)
public class LabelCommandRendererMixin {

    @Unique
    private static final String PHAZE_DRAW_TARGET =
            "Lnet/minecraft/client/font/TextRenderer;draw(Lnet/minecraft/text/Text;FFIZLorg/joml/Matrix4f;Lnet/minecraft/client/render/VertexConsumerProvider;Lnet/minecraft/client/font/TextRenderer$TextLayerType;II)V";

    @WrapOperation(
            method = "render",
            at = @At(value = "INVOKE", target = PHAZE_DRAW_TARGET),
            require = 0
    )
    private void phaze$drawUserBadge(
            TextRenderer renderer,
            Text text,
            float x,
            float y,
            int color,
            boolean shadow,
            Matrix4f matrix,
            VertexConsumerProvider consumers,
            TextRenderer.TextLayerType layerType,
            int backgroundColor,
            int light,
            Operation<Void> original,
            @Local OrderedRenderCommandQueueImpl.LabelCommand command
    ) {
        VertexConsumerProvider backdropConsumer = null;
        NametagHud module = NametagHud.getInstance();
        if (module != null && module.isEnabled()) {
            shadow = module.nametagTextShadow.isValue();
            boolean through = layerType == TextRenderer.TextLayerType.SEE_THROUGH;
            boolean backdrop = NametagBatchRenderer.ownsBackground(through, command.color(), command.backgroundColor());
            int tint = module.background.isValue() ? module.getResolvedBackgroundColor(MinecraftClient.getInstance()) : 0;
            backgroundColor = backdrop ? tint : 0;
            float radius = module.backgroundBlurRadius.getValue();
            if ((tint >>> 24) != 0 && radius > 0 && WorldOverlayRenderer.isRecording()) {
                float fade = NametagBatchRenderer.fade(command.distanceToCameraSq());
                if (fade > 0) {
                    if (backdrop) backdropConsumer = NametagBatchRenderer.capture(tint, radius, fade, !through);
                    // Record both text passes now. Never defer an Operation or a vanilla Immediate.
                    consumers = WorldOverlayRenderer.CONSUMERS;
                }
            }
        }
        original.call(renderer, text, x, y, color, shadow, matrix,
                backdropConsumer == null ? consumers : backdropConsumer, layerType, backgroundColor, light);

        if (text == null || !PhazeBadgeUtil.hasBadgePadding(text)) {
            return;
        }
        String identity = PhazeBadgeUtil.extractNametagIdentity(text.getString());
        if (identity == null || !PhazeBadgeUtil.isPhazeUser(identity)) {
            return;
        }

        boolean codeBadge = PhazeBadgeUtil.isCodeBadgeUser(identity);
        PhazeBadgeUtil.drawWorldBadge(
                matrix,
                consumers,
                layerType,
                x - 0.5F,
                y,
                8.0F,
                light,
                PhazeBadgeUtil.alphaWhite(color),
                codeBadge
        );
    }
}
