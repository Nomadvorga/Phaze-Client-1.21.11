package vorga.phazeclient.implement.menu.components.implement.other;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Identifier;
import vorga.phazeclient.api.system.animation.Animation;
import vorga.phazeclient.api.system.animation.Direction;
import vorga.phazeclient.api.system.animation.implement.DecelerateAnimation;
import vorga.phazeclient.api.system.cursor.CursorManager;
import vorga.phazeclient.api.system.font.msdf.MsdfFont;
import vorga.phazeclient.api.system.font.msdf.MsdfFonts;
import vorga.phazeclient.api.system.font.msdf.MsdfRenderer;
import vorga.phazeclient.api.system.shape.ShapeProperties;
import vorga.phazeclient.api.system.shape.batched.GuiBatch;
import vorga.phazeclient.base.QuickImports;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.base.util.MessengerService;
import vorga.phazeclient.base.util.SkinAvatarService;
import vorga.phazeclient.base.util.render.GuiMatrix;
import vorga.phazeclient.base.util.render.ScissorManager;
import vorga.phazeclient.implement.menu.MenuStyle;
import vorga.phazeclient.implement.menu.UiMsdfIconAtlas;
import vorga.phazeclient.implement.menu.components.implement.settings.SettingLabel;
import vorga.phazeclient.implement.messenger.model.GroupMember;
import vorga.phazeclient.implement.messenger.model.ServerInfo;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import static vorga.phazeclient.implement.menu.components.implement.other.MessageComposer.MENTION_NAME_MAX;
import static vorga.phazeclient.implement.menu.components.implement.other.MessageComposer.isNameChar;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerLayout.*;

/** Shared rendering primitives, viewport clipping and animation caches for one messenger window. */
final class MessengerPainter {
    private static final int HOVER_MS = 170;
    static final int MENTION_COLOR = 0xFF5AA9FF;
    static final int ADMIN_NAME_COLOR = 0xFFFF4F4F;
    static final Identifier ACCEPT_ICON = Identifier.of("phaze", "textures/menu/check.png");
    static final Identifier DECLINE_ICON = Identifier.of("phaze", "textures/menu/cross.png");
    static final Identifier SETTINGS_ICON = Identifier.of("phaze", "textures/menu/settings_filled.png");
    static final Identifier POINT_ICON = Identifier.of("phaze", "textures/modules/death_coords.png");
    static final Identifier DEATH_ICON = Identifier.of("phaze", "textures/modules/skull-outline.png");
    static final Identifier CONFIG_ICON = Identifier.ofVanilla("textures/file.png");

    private final MessengerService service;
    private final SkinAvatarService skins;
    private final Supplier<ScissorManager> scissors;
    final MessengerTextLayout textLayout = new MessengerTextLayout(MessengerPainter::renderedTextWidth);
    private final Map<String, SettingLabel> marqueeLabels = boundedCache(256);
    private final Map<String, Animation> hoverAnimations = new HashMap<>();
    private final Map<String, Animation> stateAnimations = boundedCache(256);
    private final Set<String> renderedHoverKeys = new HashSet<>();
    private float alpha = 1.0F;
    private boolean open;

    MessengerPainter(MessengerService service, SkinAvatarService skins, Supplier<ScissorManager> scissors) {
        this.service = service;
        this.skins = skins;
        this.scissors = scissors;
    }

    void setOpen(boolean next) {
        if (!open && next) hoverAnimations.clear();
        open = next;
    }

    boolean isOpen() { return open; }

    void beginFrame(float alpha) {
        this.alpha = alpha;
        renderedHoverKeys.clear();
    }

    void endFrame() {
        alpha = 1.0F;
        hoverAnimations.keySet().retainAll(renderedHoverKeys);
    }

    int applyGlobalAlpha(int color) { return MenuStyle.withAlpha(color, alpha); }
    float alpha() { return alpha; }
    int anonymousHead() { return skins.anonymousHead(); }

    static <K, V> Map<K, V> boundedCache(int limit) {
        return new LinkedHashMap<>(64, 0.75F, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
                return size() > limit;
            }
        };
    }

    ScissorManager pushViewportClip(DrawContext context, float left, float top,
                                                   float width, float bottom) {
        GuiBatch.use(context);
        GuiBatch.flush();
        ScissorManager scissor = scissors.get();
        scissor.push(GuiMatrix.mat4(context.getMatrices()), left, top,
                Math.max(0.0F, width), Math.max(0.0F, bottom - top));
        return scissor;
    }

    void popViewportClip(ScissorManager scissor) {
        try {
            GuiBatch.flush();
        } finally {
            scissor.pop();
        }
    }

    void drawMarqueeLabel(DrawContext context, String key, String text, float size,
                                  float textX, float textY, float right, float top, float height,
                                  int color, boolean bold, boolean hovered) {
        String value = text == null ? "" : text.replace('\r', ' ').replace('\n', ' ');
        SettingLabel label = marqueeLabels.computeIfAbsent(key, ignored -> new SettingLabel());
        label.updateHover(hovered);
        label.renderMsdf(context.getMatrices(), value, size, textX, textY,
                right, top, height, applyGlobalAlpha(color));
    }

    static float renderedTextWidth(String text, float size) {
        return MsdfFonts.medium().getWidth(text, size)
                + Math.max(0, text.length() - 1) * 0.025F * size;
    }

    float animatedHover(String key, boolean hovered) {
        renderedHoverKeys.add(key);
        Animation animation = hoverAnimations.computeIfAbsent(key, ignored -> new DecelerateAnimation()
                .setMs(HOVER_MS).setValue(1).setDirectionAndFinish(Direction.BACKWARDS));
        animation.setDirection(open && hovered ? Direction.FORWARDS : Direction.BACKWARDS);
        if (open && hovered) CursorManager.requestHand();
        return animation.getOutputFloat();
    }

    float animatedState(String key, boolean on) {
        Animation animation = stateAnimations.computeIfAbsent(key, ignored -> new DecelerateAnimation()
                .setMs(HOVER_MS).setValue(1).setDirectionAndFinish(on ? Direction.FORWARDS : Direction.BACKWARDS));
        animation.setDirection(on ? Direction.FORWARDS : Direction.BACKWARDS);
        return animation.getOutputFloat();
    }

    void drawButtonSurface(DrawContext context, float drawX, float drawY, float drawW, float drawH,
                                   int color, int border, float hover) {
        drawSurface(context, drawX, drawY, drawW, drawH,
                MenuStyle.mix(color, 0xFFFFFFFF, hover * 0.08F),
                MenuStyle.mix(border, 0xFFFFFFFF, hover * 0.12F));
    }

    void drawChatCard(DrawContext context, float drawX, float drawY, float drawW, float drawH,
                              float hover) {
        drawChatCard(context, drawX, drawY, drawW, drawH, hover, 1.0F);
    }

    void drawChatCard(DrawContext context, float drawX, float drawY, float drawW, float drawH,
                              float hover, float opacity) {
        int color = MenuStyle.withAlpha(MenuStyle.mix(MenuStyle.settingSurface(false), 0xFFFFFFFF,
                hover * 0.08F), opacity * 0.78F);
        int border = MenuStyle.withAlpha(MenuStyle.mix(MenuStyle.settingOutline(false), 0xFFFFFFFF,
                hover * 0.12F), opacity * 0.74F);
        QuickImports.rectangle.render(ShapeProperties.create(context.getMatrices(), drawX, drawY, drawW, drawH)
                .round(PANEL_RADIUS).softness(1.12F).thickness(1.2F)
                .outlineColor(applyGlobalAlpha(border)).color(applyGlobalAlpha(color)).build());
    }

    void drawSurface(DrawContext context, float drawX, float drawY, float drawW, float drawH, int color) {
        drawSurface(context, drawX, drawY, drawW, drawH, color, MenuStyle.BORDER);
    }

    void drawSurface(DrawContext context, float drawX, float drawY, float drawW, float drawH,
                             int color, int border) {
        QuickImports.rectangle.render(ShapeProperties.create(context.getMatrices(), drawX, drawY, drawW, drawH)
                .round(PANEL_RADIUS).thickness(1.5F)
                .outlineColor(applyGlobalAlpha(border)).color(applyGlobalAlpha(color)).build());
    }

    void drawLine(DrawContext context, float lineX, float lineY, float lineW, int color) {
        QuickImports.rectangle.render(ShapeProperties.create(context.getMatrices(), lineX, lineY, lineW, 0.8F)
                .color(applyGlobalAlpha(color)).build());
    }

    void drawBadge(DrawContext context, float rowX, float rowY, float rowW, float rowH, String value) {
        float textSize = 4.4F;
        float textWidth = MsdfFonts.bold().getWidth(value, textSize);
        float badgeWidth = Math.max(10.0F, textWidth + 2.0F);
        float badgeX = rowX + rowW - badgeWidth - 3.0F;
        drawCentered(context, value, badgeX, rowY, badgeWidth, rowH,
                textSize, MenuStyle.TEXT_PRIMARY, true);
    }

    void drawOwnStatus(DrawContext context, float x, float y, float maxWidth) {
        if (service.isSynchronizing()) {
            drawStatusText(context, x, y, Lang.t("messenger.syncing"), false, maxWidth);
        } else {
            drawStatus(context, x, y, service.isConnected(), null, maxWidth);
        }
    }

    void drawStatus(DrawContext context, float statusX, float statusY, boolean online, String server, float maxWidth) {
        String text = Lang.t(online ? "messenger.online" : "messenger.offline");
        if (online && server != null) text = text + " · " + server;
        drawStatusText(context, statusX, statusY, text, online, maxWidth);
    }

    private void drawStatusText(DrawContext context, float statusX, float statusY, String text, boolean online, float maxWidth) {
        drawText(context, textLayout.fitSingleLine(text, Math.max(10.0F, maxWidth), 4.8F, "..."), statusX, statusY,
                4.8F, online ? MenuStyle.ACCENT_GREEN : MenuStyle.TEXT_MUTED, false);
    }

    void drawCenteredStatus(DrawContext context, float boxX, float boxY, float boxW, String userId) {
        boolean online = service.isUserOnline(userId);
        String server = serverName(userId);
        String text = Lang.t(online ? "messenger.online" : "messenger.offline");
        if (online && server != null) text = text + " · " + server;
        text = textLayout.fitSingleLine(text, boxW, 4.8F, "...");
        float textW = MsdfFonts.medium().getWidth(text, 4.8F);
        drawText(context, text, boxX + (boxW - textW) / 2.0F, boxY, 4.8F,
                online ? MenuStyle.ACCENT_GREEN : MenuStyle.TEXT_MUTED, false);
    }

    void renderAvatar(DrawContext context, float avatarX, float avatarY, float size,
                              String userId, String name) {
        int head = service.isBlockedBy(userId) ? skins.anonymousHead() : skins.head(name);
        drawHead(context, head, avatarX, avatarY, size);
    }

    void drawHead(DrawContext context, int head, float drawX, float drawY, float size) {
        skins.draw(GuiMatrix.mat4(context.getMatrices()), head, drawX, drawY, size,
                applyGlobalAlpha(0xFFFFFFFF));
    }

    float avatarRadius(float size) {
        return size * SkinAvatarService.HEAD_CORNER;
    }

    void drawCentered(DrawContext context, String text, float boxX, float boxY, float boxW,
                              float boxH, float size, int color, boolean bold) {
        MsdfFont font = bold ? MsdfFonts.bold() : MsdfFonts.medium();
        drawText(context, text, MenuStyle.centerMsdfTextX(font, text, size, boxX, boxW),
                MenuStyle.centerMsdfTextY(size, boxY, boxH), size, color, bold);
    }

    void drawText(DrawContext context, String text, float textX, float textY, float size,
                          int color, boolean bold) {
        MsdfRenderer.renderText(bold ? MsdfFonts.bold() : MsdfFonts.medium(), text, size,
                applyGlobalAlpha(color), GuiMatrix.mat4(context.getMatrices()), textX, textY, 0.0F);
    }

    String serverName(String userId) {
        ServerInfo server = service.getServer(userId);
        return server == null ? null : server.name();
    }

    void renderConversationHeader(DrawContext context, float contentX, float contentY, float contentW,
                                          int mouseX, int mouseY) {
        drawChatCard(context, contentX, contentY, contentW, DIRECT_HEADER_HEIGHT, 0.0F);
        float backX = contentX + DIRECT_BACK_INSET;
        float backY = contentY + DIRECT_BACK_INSET;
        float hover = animatedHover("conversation:back",
                inside(mouseX, mouseY, backX, backY, DIRECT_BACK_SIZE, DIRECT_BACK_SIZE));
        if (hover > 0.0F) {
            drawChatCard(context, backX, backY, DIRECT_BACK_SIZE, DIRECT_BACK_SIZE, hover, hover);
        }
        UiMsdfIconAtlas.renderBackArrow(context,
                backX + DIRECT_BACK_SIZE / 2.0F, backY + DIRECT_BACK_SIZE / 2.0F, DIRECT_BACK_ICON_SIZE,
                applyGlobalAlpha(MenuStyle.mix(MenuStyle.TEXT_PRIMARY, 0xFFFFFFFF, hover * 0.18F)));
    }

    void renderAvatarGrid(DrawContext context, List<GroupMember> members,
                                  float gridX, float gridY, float size) {
        int count = Math.min(4, members.size());
        if (count <= 1) {
            GroupMember only = members.isEmpty() ? null : members.get(0);
            renderAvatar(context, gridX, gridY, size, only == null ? null : only.id(), only == null ? "Player" : only.username());
            return;
        }
        float cell = (size - 1.0F) / 2.0F;
        float[][] cells = switch (count) {
            case 2 -> new float[][]{{0, 0}, {1, 1}};
            case 3 -> new float[][]{{0, 0}, {1, 0}, {0.5F, 1}};
            default -> new float[][]{{0, 0}, {1, 0}, {0, 1}, {1, 1}};
        };
        for (int index = 0; index < count; index++) {
            GroupMember member = members.get(index);
            renderAvatar(context, gridX + cells[index][0] * (cell + 1.0F), gridY + cells[index][1] * (cell + 1.0F),
                    cell, member.id(), member.username());
        }
    }

    void drawEmptyState(DrawContext context, String text, float listX, float listTop,
                                float listW, float listBottom) {
        List<String> lines = splitToWidth(text, listW - 12.0F, EMPTY_STATE_TEXT_SIZE);
        float lineH = EMPTY_STATE_TEXT_SIZE + 3.0F;
        float top = listTop + (listBottom - listTop - lines.size() * lineH) / 2.0F;
        for (int index = 0; index < lines.size(); index++) {
            drawCentered(context, lines.get(index), listX, top + index * lineH, listW, lineH,
                    EMPTY_STATE_TEXT_SIZE, MenuStyle.TEXT_MUTED, false);
        }
    }

    void renderPrimaryButton(DrawContext context, String key, String label, float buttonX, float buttonY,
                                     float buttonW, float buttonH, boolean enabled, int mouseX, int mouseY) {
        float hover = animatedHover(key, enabled && inside(mouseX, mouseY, buttonX, buttonY, buttonW, buttonH));
        drawButtonSurface(context, buttonX, buttonY, buttonW, buttonH,
                enabled ? MenuStyle.CHIP_ACTIVE : MenuStyle.PANEL_ROW, MenuStyle.BORDER_LIGHT, hover);
        drawCentered(context, label, buttonX, buttonY, buttonW, buttonH, 5.6F,
                enabled ? MenuStyle.TEXT_PRIMARY : MenuStyle.TEXT_MUTED, true);
    }

    List<String> splitToWidth(String text, float width, float size) {
        if (renderedTextWidth(text, size) <= width) return List.of(text);
        int split = -1;
        for (int space = text.indexOf(' '); space > 0; space = text.indexOf(' ', space + 1)) {
            if (renderedTextWidth(text.substring(0, space), size) > width) break;
            split = space;
        }
        return split < 0 ? List.of(text) : List.of(text.substring(0, split), text.substring(split + 1));
    }

    static float mentionAdvance(String text, float size, boolean bold) {
        return (bold ? MsdfFonts.bold() : MsdfFonts.medium()).getWidth(text, size) + text.length() * 0.025F * size;
    }

    void drawMentionText(DrawContext context, String text, float textX, float textY, float size, int color) {
        int at = text.indexOf('@');
        if (at < 0) {
            drawText(context, text, textX, textY, size, color, false);
            return;
        }
        float drawX = textX;
        int segment = 0;
        while (at >= 0) {
            int end = at + 1;
            while (end < text.length() && end - at <= MENTION_NAME_MAX && isNameChar(text.charAt(end))) end++;
            boolean mention = end > at + 1 && (at == 0 || !isNameChar(text.charAt(at - 1)));
            if (mention) {
                if (at > segment) {
                    String plain = text.substring(segment, at);
                    drawText(context, plain, drawX, textY, size, color, false);
                    drawX += mentionAdvance(plain, size, false);
                }
                String tag = text.substring(at, end);
                drawText(context, tag, drawX, textY, size, MENTION_COLOR, false);
                drawX += mentionAdvance(tag, size, false);
                segment = end;
            }
            at = text.indexOf('@', Math.max(end, at + 1));
        }
        if (segment < text.length()) drawText(context, text.substring(segment), drawX, textY, size, color, false);
    }
}
