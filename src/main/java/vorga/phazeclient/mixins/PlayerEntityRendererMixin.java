package vorga.phazeclient.mixins;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.command.OrderedRenderCommandQueue;
import net.minecraft.client.render.entity.PlayerEntityRenderer;
import net.minecraft.client.render.entity.state.PlayerEntityRenderState;
import net.minecraft.client.render.state.CameraRenderState;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vorga.phazeclient.api.system.nametag.NametagBlurStorage;
import vorga.phazeclient.base.util.NametagTextDecorator;
import vorga.phazeclient.implement.features.modules.hud.NametagHud;
import vorga.phazeclient.implement.features.modules.hud.PingHud;
import vorga.phazeclient.implement.features.modules.hud.TabEditor;
import vorga.phazeclient.implement.features.modules.hud.TotemCounterHud;
import vorga.phazeclient.implement.cosmetics.PreviewMarker;

@Mixin(PlayerEntityRenderer.class)
public class PlayerEntityRendererMixin {

    @Unique
    private static final int PHAZE_LINE_HEIGHT = 11;

    @Inject(
            method = "renderLabelIfPresent(Lnet/minecraft/client/render/entity/state/PlayerEntityRenderState;Lnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/command/OrderedRenderCommandQueue;Lnet/minecraft/client/render/state/CameraRenderState;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private void phaze$preparePlayerNametag(PlayerEntityRenderState state, MatrixStack matrices, OrderedRenderCommandQueue queue, CameraRenderState cameraState, CallbackInfo ci) {

        if ((state instanceof PreviewMarker marker && marker.phaze$previewSelection() != null)
                || NametagHud.getInstance().shouldHide(true)) {
            ci.cancel();
        } else if (state.playerName != null) {
            NametagBlurStorage.recordLabelDistance(state.playerName, (float) Math.sqrt(state.squaredDistanceToCamera));
        }
    }

    // The first submitLabel is the optional server score. Only stack extra lines at the name.
    @WrapOperation(
            method = "renderLabelIfPresent(Lnet/minecraft/client/render/entity/state/PlayerEntityRenderState;Lnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/command/OrderedRenderCommandQueue;Lnet/minecraft/client/render/state/CameraRenderState;)V",
            at = @At(
                    value = "INVOKE", ordinal = 1,
                    target = "Lnet/minecraft/client/render/command/OrderedRenderCommandQueue;submitLabel(Lnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/util/math/Vec3d;ILnet/minecraft/text/Text;ZIDLnet/minecraft/client/render/state/CameraRenderState;)V"
            )
    )
    private void phaze$decoratePlayerNametagText(OrderedRenderCommandQueue queue, MatrixStack matrices, Vec3d pos,
            int offset, Text original, boolean seeThrough, int light, double distance, CameraRenderState camera,
            Operation<Void> op, @Local(argsOnly = true) PlayerEntityRenderState state) {
        MinecraftClient client = MinecraftClient.getInstance();
        var ping = PingHud.getInstance();
        boolean showPing = ping.isEnabled() && ping.nametagPing.isValue();
        boolean self = client.player != null && client.player.getId() == state.id;
        PlayerEntity player = client.world != null && client.world.getEntityById(state.id) instanceof PlayerEntity target
                ? target : null;
        Text pingLine = null;
        if (showPing && player != null && client.getNetworkHandler() != null) {
            var entry = client.getNetworkHandler().getPlayerListEntry(player.getUuid());
            if (entry != null && (self || !TabEditor.isNpc(entry))) {
                if (entry.getLatency() >= 0 && !original.getStyle().isObfuscated()) {
                    pingLine = ping.nametagLine(entry.getLatency(), self);
                }
            }
        }
        float meters = (float) Math.sqrt(distance);
        var counter = TotemCounterHud.getInstance();
        Text pops = player == null ? null : counter.nametagCount(player.getUuid());
        Text name = NametagTextDecorator.decoratePlayer(original, meters, self, player, pops);
        if (pops != null && counter.separateNametag.isValue()) {
            NametagBlurStorage.recordLabelDistance(pops, meters);
            int above = (pingLine == null ? 1 : 2) * PHAZE_LINE_HEIGHT;
            int popOffset = counter.renderFirst.isValue() ? offset - above : offset;
            op.call(queue, matrices, pos, popOffset, pops, seeThrough, light, distance, camera);
            if (!counter.renderFirst.isValue()) offset -= PHAZE_LINE_HEIGHT;
        }
        if (pingLine != null) {
            NametagBlurStorage.recordLabelDistance(pingLine, meters);
            int pingOffset = ping.pingAbove.isValue() ? offset - PHAZE_LINE_HEIGHT : offset;
            op.call(queue, matrices, pos, pingOffset, pingLine, seeThrough, light, distance, camera);
            if (!ping.pingAbove.isValue()) offset -= PHAZE_LINE_HEIGHT;
        }
        op.call(queue, matrices, pos, offset, name, seeThrough, light, distance, camera);

    }
}
