package vorga.phazeclient.mixins;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.PlayerListHud;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.text.MutableText;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Slice;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;
import vorga.phazeclient.base.util.PhazeBadgeUtil;
import vorga.phazeclient.api.system.hud.ExordiumAnimationBridge;
import vorga.phazeclient.implement.features.modules.hud.TabEditor;
import vorga.phazeclient.implement.features.modules.hud.TotemCounterHud;
import vorga.phazeclient.implement.features.modules.graphics.Animations;
import vorga.phazeclient.implement.features.modules.chat.NickHider;

import java.util.Collection;
import java.util.List;

@Mixin(PlayerListHud.class)
public class PlayerListHudMixin {
    @Unique
    private boolean phaze$tabTransformPushed = false;
    @Unique
    private List<PlayerListEntry> phaze$rowEntries;
    @Unique
    private int phaze$rowIndex;

    @Inject(method = "collectPlayerEntries", at = @At("RETURN"), cancellable = true)
    private void phaze$moveSelfToTop(CallbackInfoReturnable<List<PlayerListEntry>> cir) {
        MinecraftClient client = MinecraftClient.getInstance();
        Collection<PlayerListEntry> listed = client == null || client.player == null ? null
                : client.player.networkHandler.getListedPlayerListEntries();
        List<PlayerListEntry> shown = TabEditor.getInstance().moveSelfFirst(TabEditor.getInstance().visibleEntries(cir.getReturnValue()), listed);
        phaze$rowEntries = shown;
        if (shown != cir.getReturnValue()) cir.setReturnValue(shown);
    }

    @ModifyExpressionValue(method = "render", at = @At(value = "FIELD",
            target = "Lnet/minecraft/client/gui/hud/PlayerListHud;header:Lnet/minecraft/text/Text;", opcode = Opcodes.GETFIELD))
    private Text phaze$disableHeader(Text header) {
        return TabEditor.getInstance().hidesHeader() ? null : header;
    }

    @ModifyExpressionValue(method = "render", at = @At(value = "FIELD",
            target = "Lnet/minecraft/client/gui/hud/PlayerListHud;footer:Lnet/minecraft/text/Text;", opcode = Opcodes.GETFIELD))
    private Text phaze$disableFooter(Text footer) {
        return TabEditor.getInstance().hidesFooter() ? null : footer;
    }

    @ModifyExpressionValue(method = "render", at = {
            @At(value = "INVOKE", target = "Lnet/minecraft/client/MinecraftClient;isInSingleplayer()Z"),
            @At(value = "INVOKE", target = "Lnet/minecraft/network/ClientConnection;isEncrypted()Z")
    })
    private boolean phaze$playerHeads(boolean original) {
        return original && TabEditor.getInstance().showsPlayerHeads();
    }

    @ModifyExpressionValue(method = "render", at = @At(value = "CONSTANT", args = "intValue=13"))
    private int phaze$pingSlotWidth(int original) {
        return TabEditor.getInstance().pingSlotWidth(original, MinecraftClient.getInstance().textRenderer);
    }

    @ModifyArg(method = "render", index = 4, require = 1, allow = 1,
            slice = @Slice(to = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/DrawContext;drawTextWithShadow(Lnet/minecraft/client/font/TextRenderer;Lnet/minecraft/text/OrderedText;III)V", ordinal = 0)),
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/DrawContext;fill(IIIII)V"))
    private int phaze$headerColor(int original) {
        return TabEditor.getInstance().headerColor(original);
    }

    @ModifyArg(method = "render", index = 4, require = 1, allow = 1,
            slice = @Slice(from = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/DrawContext;drawTextWithShadow(Lnet/minecraft/client/font/TextRenderer;Lnet/minecraft/text/OrderedText;III)V", ordinal = 0),
                    to = @At(value = "INVOKE", target = "Lnet/minecraft/client/option/GameOptions;getTextBackgroundColor(I)I")),
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/DrawContext;fill(IIIII)V"))
    private int phaze$backgroundColor(int original) {
        return TabEditor.getInstance().backgroundColor(original);
    }

    @ModifyArg(method = "render", index = 4, require = 1, allow = 1,
            slice = @Slice(from = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/hud/PlayerListHud;renderLatencyIcon(Lnet/minecraft/client/gui/DrawContext;IIILnet/minecraft/client/network/PlayerListEntry;)V")),
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/DrawContext;fill(IIIII)V"))
    private int phaze$footerColor(int original) {
        return TabEditor.getInstance().footerColor(original);
    }

    @WrapOperation(method = "render", require = 1, allow = 1,
            slice = @Slice(from = @At(value = "INVOKE", target = "Lnet/minecraft/client/option/GameOptions;getTextBackgroundColor(I)I"),
                    to = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/hud/PlayerListHud;renderLatencyIcon(Lnet/minecraft/client/gui/DrawContext;IIILnet/minecraft/client/network/PlayerListEntry;)V")),
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/DrawContext;fill(IIIII)V"))
    private void phaze$rowColor(DrawContext context, int x1, int y1, int x2, int y2, int color, Operation<Void> operation) {
        int row = phaze$rowIndex++;
        PlayerListEntry entry = phaze$rowEntries != null && row < phaze$rowEntries.size() ? phaze$rowEntries.get(row) : null;
        operation.call(context, x1, y1, x2, y2, TabEditor.getInstance().rowColor(color, entry));
    }

    @Inject(method = "renderLatencyIcon", at = @At("HEAD"), cancellable = true)
    private void phaze$renderPingAsNumber(DrawContext context, int width, int x, int y, PlayerListEntry entry, CallbackInfo ci) {
        TabEditor editor = TabEditor.getInstance();
        if (!editor.isEnabled()) {
            return;
        }
        int ping = entry.getLatency();
        if (editor.hidesPing(ping)) {
            ci.cancel();
            return;
        }
        if (!editor.showsNumericPing()) return;
        ci.cancel();
        TextRenderer renderer = MinecraftClient.getInstance().textRenderer;
        String text = String.valueOf(ping);
        int textWidth = renderer.getWidth(text);
        int textX = x + width - textWidth - 1;
        ExordiumAnimationBridge.recordTabElement(
                context, textX - 1.0F, y - 1.0F, textX + textWidth + 1.0F, y + 10.0F
        );
        context.drawText(renderer, text, textX, y, phaze$applyTabAlpha(editor.pingTextColor(ping)), editor.pingNumberShadow.isValue());
    }

    @Inject(method = "render", at = @At("HEAD"))
    private void phaze$resetTabAnimationState(DrawContext context, int scaledWindowWidth,
                                              net.minecraft.scoreboard.Scoreboard scoreboard,
                                              net.minecraft.scoreboard.ScoreboardObjective objective,
                                              CallbackInfo ci) {
        phaze$tabTransformPushed = false;
        phaze$rowIndex = 0;
    }

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void phaze$skipInvisibleTabFrame(DrawContext context, int scaledWindowWidth,
                                             net.minecraft.scoreboard.Scoreboard scoreboard,
                                             net.minecraft.scoreboard.ScoreboardObjective objective,
                                             CallbackInfo ci) {
        Animations module = Animations.getInstance();
        if (module == null || !module.isTabSlideEnabled()) {
            return;
        }
        if (ExordiumAnimationBridge.isCapturingPlayerList()) {
            return;
        }

        float alpha = module.currentTabAlpha();
        if (alpha <= 0.018F) {
            ci.cancel();
            return;
        }
    }

    @Inject(
            method = "render",
            at = @At(
                    value = "FIELD",
                    target = "Lnet/minecraft/client/gui/hud/PlayerListHud;header:Lnet/minecraft/text/Text;",
                    opcode = Opcodes.GETFIELD,
                    ordinal = 0
            ),
            locals = LocalCapture.CAPTURE_FAILHARD
    )
    private void phaze$pushTabSlide(DrawContext context, int scaledWindowWidth,
                                    net.minecraft.scoreboard.Scoreboard scoreboard,
                                    net.minecraft.scoreboard.ScoreboardObjective objective,
                                    CallbackInfo ci,
                                    List<PlayerListEntry> entries,
                                    List<?> scoreEntries,
                                    int emptyWidth,
                                    int maxNameWidth,
                                    int maxScoreWidth,
                                    int totalPlayers,
                                    int rowsPerColumn,
                                    int columns,
                                    boolean showSkins,
                                    int scoreWidth,
                                    int columnWidth,
                                    int left,
                                    int top,
                                    int totalWidth,
                                    List<?> headerLines) {
        Animations module = Animations.getInstance();
        if (module == null || !module.isTabSlideEnabled() || phaze$tabTransformPushed) {
            return;
        }

        if (ExordiumAnimationBridge.isCapturingPlayerList()) {
            float pivotX = scaledWindowWidth * 0.5F;
            float pivotY = module.isTabSlideScaleStyle()
                    ? top
                    : top + rowsPerColumn * 9.0F * 0.5F;
            ExordiumAnimationBridge.recordTabGeometry(pivotX, pivotY);
            return;
        }

        context.getMatrices().pushMatrix();
        phaze$tabTransformPushed = true;

        if (module.isTabSlideStyle()) {
            float offsetY = module.currentTabSlideOffset();
            if (offsetY != 0.0F) {

                context.getMatrices().translate(0.0F, offsetY);
            }
            return;
        }

        float progress = module.currentTabProgress();
        float scale = Math.max(0.01F, progress);

        float pivotX = scaledWindowWidth * 0.5F;
        float pivotY = module.isTabSlideScaleStyle()
                ? top
                : top + rowsPerColumn * 9.0F * 0.5F;

        context.getMatrices().translate(pivotX, pivotY);
        context.getMatrices().scale(scale, scale);
        context.getMatrices().translate(-pivotX, -pivotY);
    }

    @Inject(method = "render", at = @At("RETURN"))
    private void phaze$popTabSlide(DrawContext context, int scaledWindowWidth,
                                   net.minecraft.scoreboard.Scoreboard scoreboard,
                                   net.minecraft.scoreboard.ScoreboardObjective objective,
                                   CallbackInfo ci) {
        Animations module = Animations.getInstance();
        if (module == null || !module.isTabSlideEnabled() || !phaze$tabTransformPushed) {
            return;
        }
        context.getMatrices().popMatrix();
        phaze$tabTransformPushed = false;
    }

    @ModifyReturnValue(method = "getPlayerName", at = @At("RETURN"))
    private Text phaze$editTabName(Text name, PlayerListEntry entry) {
        if (name == null || entry == null) return name;
        name = TabEditor.getInstance().styleOwnName(entry, name);
        name = phaze$colorTeammate(entry, name);
        NickHider hider = NickHider.getInstance();
        if (hider != null && hider.isEnabled()) name = hider.rewrite(name);
        name = TotemCounterHud.getInstance().decorateTab(name, entry.getProfile().id());
        String username = entry.getProfile().name();
        if (name != null && PhazeBadgeUtil.isPhazeUser(username)) {
            if (TabEditor.getInstance().badgeOnRight()) {
                return name.copy().append(PhazeBadgeUtil.withBadge(Text.empty(), PhazeBadgeUtil.isCodeBadgeUser(username)));
            }
            name = PhazeBadgeUtil.withBadge(name, PhazeBadgeUtil.isCodeBadgeUser(username),
                    phaze$needsExtraNickHiderPadding(entry) ? 1 : 0);
        }
        return name;
    }

    @Unique
    private static Text phaze$colorTeammate(PlayerListEntry entry, Text name) {
        if (name == null || vorga.phazeclient.base.util.MessengerService.getInstance().getTeammates().isEmpty()) return name;
        if (!vorga.phazeclient.implement.messenger.ChatWorld.isTeammate(entry.getProfile().name())) return name;
        MutableText styled = name.copy();
        styled.setStyle(styled.getStyle().withColor(vorga.phazeclient.implement.messenger.ChatWorld.TEAMMATE_COLOR));
        return styled;
    }

    @WrapOperation(
            method = "render",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/DrawContext;fill(IIIII)V"
            ),
            require = 0
    )
    private void phaze$fadeTabFill(
            DrawContext context,
            int x1,
            int y1,
            int x2,
            int y2,
            int color,
            Operation<Void> operation
    ) {
        if (ExordiumAnimationBridge.isCapturingPlayerList()) {
            ExordiumAnimationBridge.recordTabElement(context, x1, y1, x2, y2);
            operation.call(context, x1, y1, x2, y2, color);
            return;
        }
        operation.call(context, x1, y1, x2, y2, phaze$applyTabFillAlpha(color));
    }

    @WrapOperation(
            method = "render",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/PlayerSkinDrawer;draw(Lnet/minecraft/client/gui/DrawContext;Lnet/minecraft/util/Identifier;IIIZZI)V"
            ),
            require = 0
    )
    private void phaze$fadeTabPlayerHead(
            DrawContext context,
            Identifier texture,
            int x,
            int y,
            int size,
            boolean drawHat,
            boolean upsideDown,
            int color,
            Operation<Void> operation
    ) {
        if (ExordiumAnimationBridge.isCapturingPlayerList()) {
            ExordiumAnimationBridge.recordTabElement(context, x, y, x + size, y + size);
        }

        operation.call(context, texture, x, y, size, drawHat, upsideDown, phaze$applyTabAlpha(color));
    }

    @WrapOperation(
            method = "render",
            at = @At(
                    value = "INVOKE",

                    target = "Lnet/minecraft/client/gui/DrawContext;drawTextWithShadow(Lnet/minecraft/client/font/TextRenderer;Lnet/minecraft/text/Text;III)V"
            ),
            require = 0
    )
    private void phaze$drawTabBadge(
            DrawContext context,
            TextRenderer renderer,
            Text text,
            int x,
            int y,
            int color,
            Operation<Void> operation,
            @Local PlayerListEntry entry
    ) {
        ExordiumAnimationBridge.recordTabElement(
                context, x - 3.0F, y - 3.0F, x + renderer.getWidth(text) + 1.0F, y + 10.0F
        );
        var tab = TabEditor.getInstance();
        if (tab.isEnabled()) color = (color & 0xFF000000) | (tab.textColor.getColor() & 0xFFFFFF);
        int fadedColor = phaze$applyTabAlpha(color);
        if (entry != null && PhazeBadgeUtil.isPhazeUser(entry.getProfile().name())) {
            boolean codeBadge = PhazeBadgeUtil.isCodeBadgeUser(entry.getProfile().name());
            PhazeBadgeUtil.drawGuiBadge(
                    context, tab.badgeOnRight() ? x + renderer.getWidth(text) - PhazeBadgeUtil.TAB_BADGE_SIZE : x,
                    y, PhazeBadgeUtil.TAB_BADGE_SIZE,
                    PhazeBadgeUtil.alphaWhite(fadedColor), codeBadge
            );
        }
        if (!TabEditor.getInstance().drawsNameShadow()) {
            context.drawText(renderer, text, x, y, fadedColor, false);
            return;
        }
        operation.call(context, renderer, text, x, y, fadedColor);
    }

    @WrapOperation(
            method = "render",
            at = @At(
                    value = "INVOKE",

                    target = "Lnet/minecraft/client/gui/DrawContext;drawTextWithShadow(Lnet/minecraft/client/font/TextRenderer;Lnet/minecraft/text/OrderedText;III)V"
            ),
            require = 0
    )
    private void phaze$fadeTabOrderedText(
            DrawContext context,
            TextRenderer renderer,
            OrderedText text,
            int x,
            int y,
            int color,
            Operation<Void> operation
    ) {
        ExordiumAnimationBridge.recordTabElement(
                context, x - 1.0F, y - 1.0F, x + renderer.getWidth(text) + 1.0F, y + 10.0F
        );
        operation.call(context, renderer, text, x, y, phaze$applyTabAlpha(color));
    }

    @WrapOperation(
            method = {"renderHearts", "renderLatencyIcon"},
            at = @At(
                    value = "INVOKE",

                    target = "Lnet/minecraft/client/gui/DrawContext;drawGuiTexture(Lcom/mojang/blaze3d/pipeline/RenderPipeline;Lnet/minecraft/util/Identifier;IIII)V"
            ),
            require = 1
    )
    private void phaze$fadeTabGuiTexture(
            DrawContext context,
            RenderPipeline pipeline,
            Identifier texture,
            int x,
            int y,
            int width,
            int height,
            Operation<Void> operation
    ) {
        ExordiumAnimationBridge.recordTabElement(context, x, y, x + width, y + height);

        int tint = phaze$applyTabAlpha(0xFFFFFFFF);
        if (tint == 0xFFFFFFFF) {
            operation.call(context, pipeline, texture, x, y, width, height);
        } else {
            context.drawGuiTexture(pipeline, texture, x, y, width, height, tint);
        }
    }

    @WrapOperation(
            method = "renderScoreboardObjective",
            at = @At(
                    value = "INVOKE",

                    target = "Lnet/minecraft/client/gui/DrawContext;drawTextWithShadow(Lnet/minecraft/client/font/TextRenderer;Lnet/minecraft/text/Text;III)V"
            ),
            require = 0
    )
    private void phaze$fadeTabScoreText(
            DrawContext context,
            TextRenderer renderer,
            Text text,
            int x,
            int y,
            int color,
            Operation<Void> operation
    ) {
        ExordiumAnimationBridge.recordTabElement(
                context, x - 1.0F, y - 1.0F, x + renderer.getWidth(text) + 1.0F, y + 10.0F
        );
        operation.call(context, renderer, text, x, y, phaze$applyTabAlpha(color));
    }

    private static boolean phaze$needsExtraNickHiderPadding(PlayerListEntry entry) {
        NickHider hider = NickHider.getInstance();
        if (hider == null || !hider.isEnabled()) {
            return false;
        }

        MinecraftClient client = MinecraftClient.getInstance();
        return client != null
                && client.player != null
                && entry.getProfile().id().equals(client.player.getUuid());
    }

    @Unique
    private static int phaze$applyTabAlpha(int color) {
        if (ExordiumAnimationBridge.isCapturingPlayerList()) {
            return color;
        }
        Animations module = Animations.getInstance();
        if (module == null || !module.isTabSlideEnabled()) {
            return color;
        }
        float alphaMultiplier = module.currentTabAlpha();
        if (alphaMultiplier >= 0.999F) {
            return color;
        }

        int baseAlpha = color >>> 24;
        if (baseAlpha == 0 && (color & 0x00FFFFFF) != 0) {
            baseAlpha = 0xFF;
        }
        int scaledAlpha = Math.max(4, Math.min(255, Math.round(baseAlpha * alphaMultiplier)));
        return (color & 0x00FFFFFF) | (scaledAlpha << 24);
    }

    @Unique
    private static int phaze$applyTabFillAlpha(int color) {
        if (ExordiumAnimationBridge.isCapturingPlayerList()) {
            return color;
        }
        Animations module = Animations.getInstance();
        if (module == null || !module.isTabSlideEnabled()) {
            return color;
        }

        float alphaMultiplier = module.currentTabAlpha();
        if (alphaMultiplier < 0.35F) {
            alphaMultiplier = (alphaMultiplier * alphaMultiplier) / 0.35F;
        }

        int baseAlpha = color >>> 24;
        if (baseAlpha == 0 && (color & 0x00FFFFFF) != 0) {
            baseAlpha = 0xFF;
        }
        int scaledAlpha = Math.max(0, Math.min(255, Math.round(baseAlpha * alphaMultiplier)));
        return (color & 0x00FFFFFF) | (scaledAlpha << 24);
    }

}
