package vorga.phazeclient.implement.menu;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Identifier;
import vorga.phazeclient.api.system.font.msdf.MsdfFont;
import vorga.phazeclient.base.util.render.Render2DUtil;

/** Shared icon metrics, pixel alignment and colour math for the title screen and its overlays. */
final class MainMenuPaint {
    private MainMenuPaint() {}

    static final Identifier ICON_SINGLE = Identifier.of("phaze", "textures/menu/user.png");
    static final Identifier ICON_MULTI = Identifier.of("phaze", "textures/menu/users.png");
    static final Identifier ICON_TAB = Identifier.of("phaze", "textures/menu/tab.png");
    static final Identifier ICON_SETTINGS = Identifier.of("phaze", "textures/menu/settings_filled.png");
    static final Identifier ICON_CUBE = Identifier.of("phaze", "textures/menu/cube.png");
    static final Identifier ICON_EXTERNAL = Identifier.of("phaze", "textures/menu/arrow_external_bold.png");
    static final Identifier ICON_LOGOUT = Identifier.of("phaze", "textures/menu/logout.png");
    static final Identifier ICON_REALMS = Identifier.of("phaze", "textures/menu/gem_alt_filled.png");
    static final Identifier ICON_FLASHBACK = Identifier.of("phaze", "textures/menu/flashback.png");
    static final Identifier ICON_REPLAY_MOD = Identifier.of("phaze", "textures/menu/replay_mod.png");
    static final Identifier ICON_ACCOUNT_SWITCHER = Identifier.of("phaze", "textures/menu/account_switcher.png");
    static final Identifier ICON_PAINTBRUSH = Identifier.of("phaze", "textures/menu/paintbrush.png");
    static final Identifier ICON_VANILLA_MAIN_MENU = Identifier.of("phaze", "textures/menu/vanilla_main_menu.png");
    static final Identifier ICON_CROSS = Identifier.of("phaze", "textures/menu/cross.png");
    static final Identifier ICON_DOWNLOAD = Identifier.of("phaze", "textures/menu/arrow_download.png");
    static final Identifier ICON_RESET = Identifier.ofVanilla("textures/reset.png");
    private static final float MSDF_CAP_HEIGHT = 0.70F;
    static final int ICON_TINT_COLOR = 0xFF9EA7BB;

    static float animate(float current, float target, float smoothing) {
        float next = current + (target - current) * smoothing;
        return Math.abs(target - next) < 0.001F ? target : next;
    }

    static float menuRadius(float radius) {
        return radius * MenuUiSettings.getInstance().getGuiScale() / MenuUiSettings.DEFAULT_GUI_SCALE;
    }

    private static void renderMenuIconPrecise(
            DrawContext context,
            Identifier icon,
            float x,
            float y,
            float width,
            float height,
            int color,
            float msdfThickness,
            float msdfSmoothness
    ) {
        if (UiMsdfIconAtlas.renderIcon(
                context,
                icon,
                x,
                y,
                width,
                height,
                color,
                true,
                msdfThickness,
                msdfSmoothness
        )) {
            return;
        }
        FittedIconRect fittedRect = fitIconRect(x, y, width, height, getIconAspectRatio(icon));
        int textureWidth = getIconTextureWidth(icon);
        int textureHeight = getIconTextureHeight(icon);
        Render2DUtil.drawTexture(
                context.getMatrices(),
                icon,
                fittedRect.x(),
                fittedRect.x() + fittedRect.width(),
                fittedRect.y(),
                fittedRect.y() + fittedRect.height(),
                0.0F,
                textureWidth, textureHeight, 0, 0, textureWidth, textureHeight,
                color
        );
    }

    private static int getIconTextureWidth(Identifier icon) {
        if (ICON_PAINTBRUSH.equals(icon)) {
            return 288;
        }
        if (ICON_FLASHBACK.equals(icon)) {
            return 96;
        }
        if (ICON_LOGOUT.equals(icon)) {
            return 512;
        }
        if (ICON_SINGLE.equals(icon)) {
            return 224;
        }
        if (ICON_MULTI.equals(icon)) {
            return 320;
        }
        if (ICON_RESET.equals(icon)) {
            return 32;
        }
        return 256;
    }

    private static int getIconTextureHeight(Identifier icon) {
        if (ICON_PAINTBRUSH.equals(icon)) {
            return 256;
        }
        if (ICON_FLASHBACK.equals(icon)) {
            return 96;
        }
        if (ICON_LOGOUT.equals(icon)) {
            return 512;
        }
        if (ICON_RESET.equals(icon)) {
            return 32;
        }
        return 256;
    }

    private static float getIconAspectRatio(Identifier icon) {
        return UiMsdfIconAtlas.resolveAspectRatio(icon);
    }

    private static FittedIconRect fitIconRect(float x, float y, float width, float height, float aspectRatio) {
        float safeWidth = Math.max(1.0F, width);
        float safeHeight = Math.max(1.0F, height);
        float safeAspect = aspectRatio > 0.0F ? aspectRatio : 1.0F;

        float drawWidth = safeWidth;
        float drawHeight = drawWidth / safeAspect;
        if (drawHeight > safeHeight) {
            drawHeight = safeHeight;
            drawWidth = drawHeight * safeAspect;
        }

        float drawX = x + (safeWidth - drawWidth) * 0.5F;
        float drawY = y + (safeHeight - drawHeight) * 0.5F;

        return new FittedIconRect(drawX, drawY, drawWidth, drawHeight);
    }

    private record FittedIconRect(float x, float y, float width, float height) {
    }

    static float iconInkWidth(Identifier icon, float height) {
        return height * getIconAspectRatio(icon) * UiMsdfIconAtlas.ink(icon).width();
    }

    static float iconInkHeight(Identifier icon, float height) {
        return height * UiMsdfIconAtlas.ink(icon).height();
    }

    static void renderIconInkCentered(DrawContext context, Identifier icon, float centerX, float centerY, float height,
                                              int color, float msdfThickness, float msdfSmoothness) {
        UiMsdfIconAtlas.IconInk ink = UiMsdfIconAtlas.ink(icon);
        float width = height * getIconAspectRatio(icon);
        renderMenuIconPrecise(context, icon, centerX - width * ink.centerX(), centerY - height * ink.centerY(),
                width, height, color, msdfThickness, msdfSmoothness);
    }

    static void renderIconInkCentered(DrawContext context, Identifier icon, float centerX, float centerY, float height, int color) {
        renderIconInkCentered(context, icon, centerX, centerY, height, color, 0.0F, 0.42F);
    }

    static float textXForInkLeft(MsdfFont font, String text, float size, float inkLeft) {
        return inkLeft - font.getInkLeft(text, size);
    }

    static float textXForInkRight(MsdfFont font, String text, float size, float inkRight) {
        return inkRight - font.getInkRight(text, size);
    }

    static float textXForInkCenter(MsdfFont font, String text, float size, float centerX) {
        return centerX - (font.getInkLeft(text, size) + font.getInkRight(text, size)) * 0.5F;
    }

    static float textYForCapCenter(float size, float centerY) {
        return centerY - MSDF_CAP_HEIGHT * size * 0.5F;
    }

    static float capHeight(float size) {
        return MSDF_CAP_HEIGHT * size;
    }

    static int lerpArgb(int from, int to, float progress) {
        float clamped = Math.max(0.0F, Math.min(1.0F, progress));
        int fromA = (from >>> 24) & 0xFF;
        int fromR = (from >>> 16) & 0xFF;
        int fromG = (from >>> 8) & 0xFF;
        int fromB = from & 0xFF;
        int toA = (to >>> 24) & 0xFF;
        int toR = (to >>> 16) & 0xFF;
        int toG = (to >>> 8) & 0xFF;
        int toB = to & 0xFF;
        int a = Math.round(fromA + (toA - fromA) * clamped);
        int r = Math.round(fromR + (toR - fromR) * clamped);
        int g = Math.round(fromG + (toG - fromG) * clamped);
        int b = Math.round(fromB + (toB - fromB) * clamped);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    static int scaleColorAlpha(int color, float alpha) {
        float clamped = Math.max(0.0F, Math.min(1.0F, alpha));
        int baseAlpha = (color >>> 24) & 0xFF;
        int scaledAlpha = Math.round(baseAlpha * clamped);
        return (color & 0x00FFFFFF) | (scaledAlpha << 24);
    }
}
