package vorga.phazeclient.implement.menu.components.implement.other;

import vorga.phazeclient.base.util.render.GuiMatrix;

import org.joml.Matrix3x2fc;
import org.joml.Matrix3x2fStack;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import vorga.phazeclient.api.system.animation.Animation;
import vorga.phazeclient.api.system.animation.Direction;
import vorga.phazeclient.api.system.animation.implement.DecelerateAnimation;
import vorga.phazeclient.api.system.font.msdf.MsdfFonts;
import vorga.phazeclient.api.system.font.msdf.MsdfRenderer;
import vorga.phazeclient.api.system.shape.ShapeProperties;
import vorga.phazeclient.api.system.shape.batched.BatchedRectangle;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.base.util.math.MathUtil;
import vorga.phazeclient.implement.config.ConfigManager;
import vorga.phazeclient.implement.menu.MenuScreen;
import vorga.phazeclient.implement.menu.MenuStyle;
import vorga.phazeclient.implement.menu.UiMsdfIconAtlas;
import vorga.phazeclient.implement.menu.components.AbstractComponent;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

public class ConfigsViewComponent extends AbstractComponent {

    private static final float CARD_HEIGHT = 54.0F;
    private static final float CARD_GAP = 4.0F;
    private static final float CARD_RADIUS = 4.0F;
    private static final int CARD_COLUMNS = 3;
    private static final float CARD_PAD = 8.0F;
    private static final float CARD_ICON_SIZE = 16.0F;
    private static final float NAME_SIZE = 7.0F;
    private static final float META_SIZE = 5.6F;
    private static final Identifier ICON_TIME = Identifier.of("phaze", "textures/configs/time.png");
    private static final Identifier ICON_FILE = Identifier.of("phaze", "textures/configs/file.png");
    private static final Identifier ICON_FILE_IMPORT = Identifier.of("phaze", "textures/configs/file_import.png");
    private static final Identifier ICON_SIZE = Identifier.of("phaze", "textures/configs/size.png");
    private static final Identifier ICON_CLOUD = Identifier.of("phaze", "textures/configs/cloud.png");

    private static final float ACTION_BUTTON_SIZE = 14.0F;
    private static final float ACTION_BUTTON_GAP = 3.0F;
    private static final float ACTION_BUTTON_RADIUS = 3.5F;
    private static final float ACTION_BUTTON_OUTLINE_THICKNESS = 1.5F;
    private static final float ACTION_ICON_SIZE = 8.5F;
    private static final float ACTIONS_TRAIL_PAD = 6.0F;
    private static final float ACTIONS_BOTTOM_PAD = 6.0F;

    private static final float META_ICON_SIZE = 8.0F;
    private static final float META_ICON_SMOOTHNESS = 0.30F;
    private static final float META_ICON_GAP = 3.0F;
    private static final float META_GROUP_GAP = 8.0F;

    private static final float TOP_MARGIN = 50.0F;
    private static final float BOTTOM_MARGIN = 2.0F;
    private static final float SIDE_MARGIN = 12.0F;

    private final Animation openAnim = new DecelerateAnimation().setMs(1).setValue(1);
    private final MatrixStack cardIconMatrices = new MatrixStack();
    private final Map<String, Animation> rowHoverAnims = new HashMap<>();

    private final Map<String, Animation> actionHoverAnims = new HashMap<>();

    private final Map<String, Animation> activeAnims = new HashMap<>();

    private KebabPopup popup = null;

    private boolean open = false;

    private final Map<String, String> sizeCache = new LinkedHashMap<>();
    private final Map<String, Long> modifiedTimeCache = new LinkedHashMap<>();
    private final Map<String, String> relativeModifiedCache = new LinkedHashMap<>();
    private final Map<String, Boolean> importedCache = new LinkedHashMap<>();
    private final SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm", Locale.ROOT);
    private long nextRelativeRefreshMs = 0L;

    private float scrollOffset = 0.0F;
    private float smoothScrollOffset = 0.0F;
    private float maxScrollOffset = 0.0F;

    public void open() {
        this.open = true;
        this.openAnim.setDirection(Direction.FORWARDS);
        if (this.popup != null) this.popup.close();
        this.popup = null;
        this.scrollOffset = 0.0F;
        this.smoothScrollOffset = 0.0F;
        refreshMetadataCaches();
    }

    public void close() {
        this.open = false;
        this.openAnim.setDirection(Direction.BACKWARDS);
        if (this.popup != null) this.popup.close();
    }

    public boolean isOpen() {
        return open || openAnim.getOutputFloat() > 0.001F;
    }

    public boolean isActive() { return open; }

    public boolean shouldRender() { return isOpen(); }

    private void refreshMetadataCaches() {
        sizeCache.clear();
        modifiedTimeCache.clear();
        relativeModifiedCache.clear();
        importedCache.clear();
        ConfigManager mgr = ConfigManager.getInstance();
        long now = System.currentTimeMillis();
        for (String name : mgr.getConfigList()) {
            File file = mgr.getConfigFile(name);
            boolean exists = file.exists();
            long mtime = exists ? file.lastModified() : 0L;
            sizeCache.put(name, exists ? humanReadableSize(file.length()) : "—");
            modifiedTimeCache.put(name, mtime);
            relativeModifiedCache.put(name, humanReadableModified(now, mtime));
            importedCache.put(name, mgr.isImportedConfig(name));
        }
        nextRelativeRefreshMs = now + 1000L;
    }

    private void refreshRelativeModifiedCache() {
        long now = System.currentTimeMillis();
        if (now < nextRelativeRefreshMs) {
            return;
        }
        for (Map.Entry<String, Long> entry : modifiedTimeCache.entrySet()) {
            relativeModifiedCache.put(entry.getKey(), humanReadableModified(now, entry.getValue()));
        }
        nextRelativeRefreshMs = now + 1000L;
    }

    public void refreshAfterImport() {
        refreshMetadataCaches();
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        if (!open && openAnim.getOutputFloat() <= 0.001F) return;

        float fadeAlpha = openAnim.getOutputFloat() * globalAlpha;
        refreshRelativeModifiedCache();

        float listX = x + SIDE_MARGIN;
        float listW = width - SIDE_MARGIN * 2.0F;
        float listTop = y + TOP_MARGIN;
        float listBottom = y + height - BOTTOM_MARGIN;

        renderRows(context, mouseX, mouseY, listX, listTop, listW, listBottom, fadeAlpha);

        if (popup != null) {
            popup.render(context, mouseX, mouseY, fadeAlpha);
            if (popup.isFullyClosed()) {
                popup = null;
            }
        }
    }

    private void renderRows(DrawContext context, int mouseX, int mouseY,
                            float listX, float listY, float listW, float listBottom,
                            float fadeAlpha) {
        Matrix3x2fStack matrix = context.getMatrices();
        // Keep 1.21.11 GUI geometry native while using the final v1.2 atlas API.
        cardIconMatrices.peek().getPositionMatrix().set(GuiMatrix.mat4(matrix));
        ConfigManager mgr = ConfigManager.getInstance();
        String[] names = mgr.getConfigList();

        float listH = listBottom - listY;
        int rowCount = (names.length + CARD_COLUMNS - 1) / CARD_COLUMNS;
        float contentH = rowCount * (CARD_HEIGHT + CARD_GAP) - CARD_GAP;
        maxScrollOffset = Math.max(0.0F, contentH - listH);
        if (scrollOffset < 0.0F) scrollOffset = 0.0F;
        if (scrollOffset > maxScrollOffset) scrollOffset = maxScrollOffset;
        smoothScrollOffset = (float) MathUtil.interpolateSmooth(3.2D, smoothScrollOffset, scrollOffset);
        if (Math.abs(smoothScrollOffset - scrollOffset) < 0.01F) {
            smoothScrollOffset = scrollOffset;
        }

        BatchedRectangle.flushIfBatching();
        context.enableScissor((int) listX, (int) listY,
                (int) (listX + listW), (int) listBottom);
        vorga.phazeclient.base.util.render.ScissorManager scissorManager =
                vorga.phazeclient.core.Main.getInstance().getScissorManager();
        scissorManager.push(GuiMatrix.mat4(matrix), listX, listY, listW, listBottom - listY);
        try {
            float cardW = (listW - CARD_GAP * (CARD_COLUMNS - 1)) / CARD_COLUMNS;
            boolean withinViewport = inViewport(mouseX, mouseY, (int) listX, (int) listY,
                    (int) (listX + listW) - (int) listX, (int) listBottom - (int) listY);
            for (int i = 0; i < names.length; i++) {
                int column = i % CARD_COLUMNS;
                int row = i / CARD_COLUMNS;
                float cardX = listX + column * (cardW + CARD_GAP);
                float cardY = listY + row * (CARD_HEIGHT + CARD_GAP) - smoothScrollOffset;
                if (cardY + CARD_HEIGHT > listY && cardY < listBottom) {
                    renderCard(matrix, withinViewport ? mouseX : Integer.MIN_VALUE,
                            withinViewport ? mouseY : Integer.MIN_VALUE,
                            cardX, cardY, cardW, names[i], fadeAlpha);
                }
            }
        } finally {
            BatchedRectangle.flushIfBatching();
            context.disableScissor();
            scissorManager.pop();
        }
    }

    private void renderCard(Matrix3x2fc matrix, int mouseX, int mouseY,
                            float cardX, float cardY, float cardW,
                            String name, float fadeAlpha) {
        boolean hovered = MathUtil.isHovered(mouseX, mouseY, cardX, cardY, cardW, CARD_HEIGHT);
        if (hovered) {
            vorga.phazeclient.api.system.cursor.CursorManager.requestHand();
        }
        Animation rowAnim = rowHoverAnims.computeIfAbsent(name,
                k -> new DecelerateAnimation().setMs(160).setValue(1));
        rowAnim.setDirection(hovered ? Direction.FORWARDS : Direction.BACKWARDS);
        float h = rowAnim.getOutputFloat();

        boolean isActive = name.equalsIgnoreCase(ConfigManager.getInstance().getCurrentConfigName());
        Animation activeAnim = activeAnims.computeIfAbsent(name,
                k -> new DecelerateAnimation().setMs(300).setValue(1));
        activeAnim.setDirection(isActive ? Direction.FORWARDS : Direction.BACKWARDS);
        float activeT = activeAnim.getOutputFloat();
        int selectedBorder = MenuStyle.mix(MenuStyle.BORDER_LIGHT, MenuStyle.CHIP_ACTIVE, 0.72F);
        int outline = MenuStyle.mix(MenuStyle.BORDER, selectedBorder, activeT);
        outline = MenuStyle.mix(outline, MenuStyle.BORDER_LIGHT, h * 0.55F);
        int fill = MenuStyle.mix(MenuStyle.CARD_BG, MenuStyle.TEXT_PRIMARY, h * 0.10F);
        rectangle.render(ShapeProperties.create(matrix, cardX, cardY, cardW, CARD_HEIGHT)
                .round(CARD_RADIUS).thickness(1.5F + 0.7F * activeT)
                .outlineColor(MenuStyle.withAlpha(outline, fadeAlpha))
                .color(MenuStyle.withAlpha(fill, fadeAlpha * 0.92F))
                .build());

        boolean imported = importedCache.getOrDefault(name, Boolean.FALSE);
        UiMsdfIconAtlas.renderIcon(cardIconMatrices, imported ? ICON_FILE_IMPORT : ICON_FILE,
                cardX + CARD_PAD, cardY + CARD_PAD, CARD_ICON_SIZE, CARD_ICON_SIZE,
                MenuStyle.withAlpha(MenuStyle.TEXT_PRIMARY, fadeAlpha * 0.85F));

        float textX = cardX + CARD_PAD + CARD_ICON_SIZE + 6.0F;
        float nameY = cardY + CARD_PAD + 1.0F;
        float metaCenterY = nameY + NAME_SIZE + 5.5F;
        float nameMaxW = cardW - (textX - cardX) - CARD_PAD;
        MsdfRenderer.renderText(
                MsdfFonts.bold(), fitLabel(name, nameMaxW), NAME_SIZE,
                MenuStyle.withAlpha(MenuStyle.TEXT_PRIMARY, fadeAlpha),
                GuiMatrix.mat4(matrix),
                textX,
                nameY,
                0.0F
        );
        renderRowMeta(matrix, cardX, textX, metaCenterY, cardW, name, imported, fadeAlpha);
        renderActionButtons(matrix, mouseX, mouseY, cardX, cardY, cardW, name, fadeAlpha);
    }

    private static String fitLabel(String text, float maxWidth) {
        if (MsdfFonts.bold().getWidth(text, NAME_SIZE) <= maxWidth) return text;
        String ellipsis = "…";
        float ellipsisWidth = MsdfFonts.bold().getWidth(ellipsis, NAME_SIZE);
        StringBuilder builder = new StringBuilder(text);
        while (builder.length() > 1
                && MsdfFonts.bold().getWidth(builder.toString(), NAME_SIZE) + ellipsisWidth > maxWidth) {
            builder.deleteCharAt(builder.length() - 1);
        }
        return builder.append(ellipsis).toString();
    }

    private void renderRowMeta(Matrix3x2fc matrix, float cardX, float textX, float metaCenterY,
                               float cardW, String configName, boolean imported, float fadeAlpha) {
        int metaColor = MenuStyle.withAlpha(MenuStyle.TEXT_MUTED, fadeAlpha * 0.95F);
        String sizeLabel = sizeCache.getOrDefault(configName, "—");
        String modifiedLabel = imported
                ? Lang.translate("Cloud")
                : relativeModifiedCache.getOrDefault(configName, "—");
        Identifier modifiedIcon = imported ? ICON_CLOUD : ICON_TIME;
        float startX = textX;
        float available = cardX + cardW - CARD_PAD - startX;
        float total = metaChipWidth(sizeLabel) + META_GROUP_GAP + metaChipWidth(modifiedLabel);
        if (total > available) startX = cardX + CARD_PAD;
        float cursorX = renderMetaChip(matrix, startX, metaCenterY,
                ICON_SIZE, sizeLabel, metaColor, META_ICON_SIZE);
        cursorX += META_GROUP_GAP;
        renderMetaChip(matrix, cursorX, metaCenterY,
                modifiedIcon, modifiedLabel, metaColor, META_ICON_SIZE);
    }

    private static float metaChipWidth(String label) {
        return META_ICON_SIZE + META_ICON_GAP + MsdfFonts.bold().getWidth(label, META_SIZE);
    }

    private float renderMetaChip(Matrix3x2fc matrix, float startX, float centerY,
                                        Identifier icon, String label, int color, float iconSize) {
        UiMsdfIconAtlas.renderIconInkFitted(cardIconMatrices, icon,
                startX + iconSize * 0.5F, centerY,
                iconSize, iconSize, color, 0.0F, META_ICON_SMOOTHNESS);
        float labelX = startX + iconSize + META_ICON_GAP;
        float labelY = MenuStyle.centerMsdfTextY(META_SIZE, centerY - iconSize * 0.5F, iconSize);
        MsdfRenderer.renderText(
                MsdfFonts.bold(), label, META_SIZE,
                color,
                GuiMatrix.mat4(matrix),
                labelX, labelY, 0.0F
        );
        return labelX + MsdfFonts.bold().getWidth(label, META_SIZE);
    }

    private String humanReadableSize(long bytes) {
        if (bytes < 0L) return "—";
        if (bytes < 1024L) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024.0) return String.format(Locale.ROOT, "%.1f KB", kb);
        double mb = kb / 1024.0;
        return String.format(Locale.ROOT, "%.1f MB", mb);
    }

    private String humanReadableModified(long now, long modifiedAt) {
        if (modifiedAt <= 0L) return "—";
        long delta = now - modifiedAt;
        if (delta < 0L) delta = 0L;
        long sec = delta / 1000L;
        if (sec < 60L) return Lang.translate("just now");
        long min = sec / 60L;
        if (min < 60L) return formatRelativeAgo(min, "minute");
        java.util.Calendar modified = java.util.Calendar.getInstance();
        modified.setTimeInMillis(modifiedAt);
        java.util.Calendar day = java.util.Calendar.getInstance();
        day.setTimeInMillis(now);
        boolean russian = Lang.RU.equals(Lang.getActive());
        String clock = timeFormat.format(new Date(modifiedAt));
        if (sameDay(modified, day)) return (russian ? "Сегодня, " : "Today, ") + clock;
        day.add(java.util.Calendar.DAY_OF_YEAR, -1);
        if (sameDay(modified, day)) return (russian ? "Вчера, " : "Yesterday, ") + clock;
        long hr = min / 60L;
        long dayCount = hr / 24L;
        if (dayCount < 30L) return formatRelativeAgo(dayCount, "day");
        long mon = dayCount / 30L;
        if (mon < 12L) return formatRelativeAgo(mon, "month");
        long yr = mon / 12L;
        return formatRelativeAgo(yr, "year");
    }

    private static boolean sameDay(java.util.Calendar a, java.util.Calendar b) {
        return a.get(java.util.Calendar.YEAR) == b.get(java.util.Calendar.YEAR)
                && a.get(java.util.Calendar.DAY_OF_YEAR) == b.get(java.util.Calendar.DAY_OF_YEAR);
    }

    private String formatRelativeAgo(long value, String unit) {
        if (!Lang.RU.equals(Lang.getActive())) {
            return value + " " + unit + (value == 1L ? " ago" : "s ago");
        }
        return switch (unit) {
            case "minute" -> formatRelativeAgoRu(value, "минуту", "минуты", "минут");
            case "hour" -> formatRelativeAgoRu(value, "час", "часа", "часов");
            case "day" -> formatRelativeAgoRu(value, "день", "дня", "дней");
            case "month" -> formatRelativeAgoRu(value, "месяц", "месяца", "месяцев");
            case "year" -> formatRelativeAgoRu(value, "год", "года", "лет");
            default -> value + " " + unit;
        };
    }

    private String formatRelativeAgoRu(long value, String singular, String paucal, String plural) {
        return value + " " + russianPlural(value, singular, paucal, plural) + " назад";
    }

    private String russianPlural(long value, String singular, String paucal, String plural) {
        long mod100 = value % 100L;
        long mod10 = value % 10L;
        if (mod100 >= 11L && mod100 <= 14L) return plural;
        if (mod10 == 1L) return singular;
        if (mod10 >= 2L && mod10 <= 4L) return paucal;
        return plural;
    }

    private enum ActionKind {
        RENAME("textures/edit.png"),
        SHARE("textures/share.png"),
        DELETE("textures/trash.png");

        final String texture;
        ActionKind(String texture) {
            this.texture = texture;
        }
    }

    private void renderActionButtons(Matrix3x2fc matrix, int mouseX, int mouseY,
                                     float cardX, float cardY, float cardW,
                                     String configName, float fadeAlpha) {
        ActionKind[] kinds = ActionKind.values();
        float totalW = kinds.length * ACTION_BUTTON_SIZE
                + (kinds.length - 1) * ACTION_BUTTON_GAP;
        float startX = cardX + cardW - totalW - ACTIONS_TRAIL_PAD;
        float btnY = cardY + CARD_HEIGHT - ACTION_BUTTON_SIZE - ACTIONS_BOTTOM_PAD;
        for (int i = 0; i < kinds.length; i++) {
            ActionKind kind = kinds[i];
            float btnX = startX + i * (ACTION_BUTTON_SIZE + ACTION_BUTTON_GAP);
            renderActionButton(matrix, mouseX, mouseY, btnX, btnY, configName, kind, fadeAlpha);
        }
    }

    private void renderActionButton(Matrix3x2fc matrix, int mouseX, int mouseY,
                                    float btnX, float btnY, String configName,
                                    ActionKind kind, float fadeAlpha) {
        boolean hover = MathUtil.isHovered(mouseX, mouseY, btnX, btnY, ACTION_BUTTON_SIZE, ACTION_BUTTON_SIZE);
        if (hover) {
            vorga.phazeclient.api.system.cursor.CursorManager.requestHand();
        }
        String key = configName + "::" + kind.name();
        Animation a = actionHoverAnims.computeIfAbsent(key,
                k -> new DecelerateAnimation().setMs(140).setValue(1));
        a.setDirection(hover ? Direction.FORWARDS : Direction.BACKWARDS);
        float h = a.getOutputFloat();

        boolean delete = kind == ActionKind.DELETE;
        int plateFill = delete
                ? MenuStyle.mix(MenuStyle.PANEL_BG, 0xFFB55F73, 0.14F + h * 0.12F)
                : MenuStyle.mix(MenuStyle.PANEL_CHIP, MenuStyle.CARD_OPTIONS, 0.35F + h * 0.15F);
        int plateOutline = delete
                ? MenuStyle.mix(0xFFB55F73, 0xFFFF9BAA, 0.25F + h * 0.50F)
                : MenuStyle.mix(MenuStyle.BORDER, MenuStyle.BORDER_LIGHT, 0.20F + h * 0.60F);
        rectangle.render(ShapeProperties.create(matrix, btnX, btnY, ACTION_BUTTON_SIZE, ACTION_BUTTON_SIZE)
                .round(ACTION_BUTTON_RADIUS).thickness(ACTION_BUTTON_OUTLINE_THICKNESS)
                .outlineColor(MenuStyle.withAlpha(plateOutline, fadeAlpha))
                .color(MenuStyle.withAlpha(plateFill, fadeAlpha))
                .build());
        int color = delete
                ? MenuStyle.mix(0xFFB55F73, 0xFFFF9BAA, 0.30F + h * 0.55F)
                : MenuStyle.mix(MenuStyle.TEXT_MUTED, MenuStyle.TEXT_PRIMARY, 0.30F + h * 0.55F);
        float iconX = btnX + (ACTION_BUTTON_SIZE - ACTION_ICON_SIZE) * 0.5F;
        float iconY = btnY + (ACTION_BUTTON_SIZE - ACTION_ICON_SIZE) * 0.5F;
        image.setTexture(kind.texture)
                .render(ShapeProperties.create(matrix, iconX, iconY, ACTION_ICON_SIZE, ACTION_ICON_SIZE)
                        .color(MenuStyle.withAlpha(color, fadeAlpha))
                        .build());
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (!open) return false;
        if (button != 0) return false;

        if (popup != null && popup.isInteractive()) {
            if (popup.handleClick(mouseX, mouseY)) {
                popup.close();
                return true;
            }

            popup.close();
        }

        float listX = x + SIDE_MARGIN;
        float listW = width - SIDE_MARGIN * 2.0F;
        float listTop = y + TOP_MARGIN;
        float listBottom = y + height - BOTTOM_MARGIN;
        if (mouseY < listTop || mouseY > listBottom) return false;
        if (mouseX < listX || mouseX > listX + listW) return false;

        ConfigManager mgr = ConfigManager.getInstance();
        String[] names = mgr.getConfigList();
        float cardW = (listW - CARD_GAP * (CARD_COLUMNS - 1)) / CARD_COLUMNS;
        ActionKind[] kinds = ActionKind.values();
        float actionsTotalW = kinds.length * ACTION_BUTTON_SIZE
                + (kinds.length - 1) * ACTION_BUTTON_GAP;
        for (int i = 0; i < names.length; i++) {
            String name = names[i];
            int column = i % CARD_COLUMNS;
            int row = i / CARD_COLUMNS;
            float cardX = listX + column * (cardW + CARD_GAP);
            float cardY = listTop + row * (CARD_HEIGHT + CARD_GAP) - smoothScrollOffset;
            if (cardY + CARD_HEIGHT > listTop && cardY < listBottom) {
                float actionsStartX = cardX + cardW - actionsTotalW - ACTIONS_TRAIL_PAD;
                float btnY = cardY + CARD_HEIGHT - ACTION_BUTTON_SIZE - ACTIONS_BOTTOM_PAD;

                ActionKind hit = null;
                for (int k = 0; k < kinds.length; k++) {
                    float btnX = actionsStartX + k * (ACTION_BUTTON_SIZE + ACTION_BUTTON_GAP);
                    if (MathUtil.isHovered(mouseX, mouseY, btnX, btnY, ACTION_BUTTON_SIZE, ACTION_BUTTON_SIZE)) {
                        hit = kinds[k];
                        break;
                    }
                }
                if (hit != null) {
                    playButtonClickSound();
                    handleActionClick(name, hit);
                    return true;
                }

                if (MathUtil.isHovered(mouseX, mouseY, cardX, cardY, cardW, CARD_HEIGHT)) {
                    playButtonClickSound();
                    mgr.loadConfig(name);
                    refreshMetadataCaches();
                    return true;
                }
            }
        }
        return false;
    }

    private void handleActionClick(String configName, ActionKind kind) {
        switch (kind) {
            case RENAME -> MenuScreen.INSTANCE.openConfigRenameModal(configName, this::refreshMetadataCaches);
            case SHARE -> MenuScreen.INSTANCE.openConfigShareModal(configName);
            case DELETE -> {
                ConfigManager.getInstance().deleteConfig(configName);
                refreshMetadataCaches();
            }
        }
    }

    public boolean isPopupOpen() {
        return popup != null && popup.isInteractive();
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double amount) {
        if (!open) return false;
        scrollOffset -= (float) amount * (CARD_HEIGHT + CARD_GAP);
        if (scrollOffset < 0.0F) scrollOffset = 0.0F;
        if (scrollOffset > maxScrollOffset) scrollOffset = maxScrollOffset;
        return true;
    }

    private static String nextRename(String base) {
        for (int i = 2; i < 100; i++) {
            String candidate = base + "_" + i;
            if (!ConfigManager.getInstance().getConfigFile(candidate).exists()) {
                return candidate;
            }
        }
        return base + "_" + System.currentTimeMillis();
    }

    private static void renameConfig(String oldName, String newName) {
        ConfigManager mgr = ConfigManager.getInstance();
        try {
            java.lang.reflect.Method renameMethod =
                    mgr.getClass().getMethod("renameConfig", String.class, String.class);
            renameMethod.invoke(mgr, oldName, newName);
            return;
        } catch (Throwable ignored) {}
        try {
            File from = mgr.getConfigFile(oldName);
            File to = mgr.getConfigFile(newName);
            if (from.exists() && !to.exists()) {
                from.renameTo(to);
                if (oldName.equalsIgnoreCase(mgr.getCurrentConfigName())) {
                    mgr.loadConfig(newName);
                }
            }
        } catch (Throwable ignored) {}
    }

    private static final class KebabPopup {
        private static final float ITEM_H = 16.0F;
        private static final float WIDTH = 100.0F;
        private static final float TEXT_SIZE = 6.5F;
        private static final String[] ITEMS = {"kebab.share", "kebab.rename", "kebab.delete"};

        private final String configName;
        private final float anchorX;
        private final float anchorY;
        private final ConfigsViewComponent owner;
        private final Animation fade;
        private final Animation[] itemHover;
        private boolean closing = false;

        KebabPopup(String configName, float anchorX, float anchorY, ConfigsViewComponent owner) {
            this.configName = configName;
            this.anchorX = anchorX;
            this.anchorY = anchorY;
            this.owner = owner;
            this.fade = new DecelerateAnimation().setMs(140).setValue(1);
            this.fade.setDirectionAndFinish(Direction.BACKWARDS);
            this.fade.setDirection(Direction.FORWARDS);
            this.itemHover = new Animation[ITEMS.length];
            for (int i = 0; i < ITEMS.length; i++) {
                itemHover[i] = new DecelerateAnimation().setMs(140).setValue(1);
                itemHover[i].setDirectionAndFinish(Direction.BACKWARDS);
            }
        }

        void close() {
            this.closing = true;
            this.fade.setDirection(Direction.BACKWARDS);
            for (Animation anim : itemHover) {
                anim.setDirection(Direction.BACKWARDS);
            }
        }

        boolean isInteractive() {
            return !closing;
        }

        boolean isFullyClosed() {
            return closing && fade.getOutputFloat() <= 0.001F;
        }

        void render(DrawContext context, int mouseX, int mouseY, float menuFadeAlpha) {
            Matrix3x2fStack matrix = context.getMatrices();
            float a = fade.getOutputFloat() * menuFadeAlpha;
            if (a <= 0.001F) return;

            float popupX = anchorX - WIDTH;
            float popupY = anchorY + 4.0F;
            float popupH = ITEMS.length * ITEM_H;
            float menuBottom = owner.y + owner.height - 8.0F;
            if (popupY + popupH > menuBottom) {
                popupY = anchorY - popupH - 12.0F;
            }
            float menuLeft = owner.x + 6.0F;
            if (popupX < menuLeft) popupX = menuLeft;

            int fill = MenuStyle.mix(MenuStyle.PANEL_CONTENT, 0x000000FF, 0.10F);
            rectangle.render(ShapeProperties.create(matrix, popupX, popupY, WIDTH, popupH)
                    .round(5.0F).softness(1.0F).thickness(1.2F)
                    .outlineColor(MenuStyle.withAlpha(MenuStyle.BORDER, a))
                    .color(MenuStyle.withAlpha(fill, a * 0.97F))
                    .build());

            for (int i = 0; i < ITEMS.length; i++) {
                float iy = popupY + i * ITEM_H;

                boolean hover = !closing
                        && MathUtil.isHovered(mouseX, mouseY, popupX, iy, WIDTH, ITEM_H);
                itemHover[i].setDirection(hover ? Direction.FORWARDS : Direction.BACKWARDS);
                float hoverAlpha = itemHover[i].getOutputFloat();

                if (hoverAlpha > 0.001F) {
                    int hoverFill = MenuStyle.mix(MenuStyle.CARD_OPTIONS, MenuStyle.PANEL_CHIP, 0.35F);
                    rectangle.render(ShapeProperties.create(matrix, popupX, iy, WIDTH, ITEM_H)
                            .round(3.0F)
                            .color(MenuStyle.withAlpha(hoverFill, a * 0.85F * hoverAlpha))
                            .build());
                }
                int baseTextColor = MenuStyle.TEXT_PRIMARY;
                int textColor = i == 2
                        ? MenuStyle.mix(baseTextColor, 0xFFE05050, hoverAlpha)
                        : baseTextColor;
                MsdfRenderer.renderText(
                        MsdfFonts.bold(), Lang.t(ITEMS[i]), TEXT_SIZE,
                        MenuStyle.withAlpha(textColor, a),
                        GuiMatrix.mat4(matrix),
                        popupX + 10.0F,
                        MenuStyle.centerMsdfTextY(TEXT_SIZE, iy, ITEM_H),
                        0.0F
                );
            }
        }

        boolean handleClick(double mouseX, double mouseY) {
            float popupX = anchorX - WIDTH;
            float popupY = anchorY + 4.0F;
            float popupH = ITEMS.length * ITEM_H;
            float menuBottom = owner.y + owner.height - 8.0F;
            if (popupY + popupH > menuBottom) popupY = anchorY - popupH - 12.0F;
            float menuLeft = owner.x + 6.0F;
            if (popupX < menuLeft) popupX = menuLeft;

            if (!MathUtil.isHovered(mouseX, mouseY, popupX, popupY, WIDTH, popupH)) return false;
            int idx = (int) ((mouseY - popupY) / ITEM_H);
            if (idx < 0 || idx >= ITEMS.length) return false;

            switch (idx) {
                case 0 -> MenuScreen.INSTANCE.openConfigShareModal(configName);
                case 1 -> MenuScreen.INSTANCE.openConfigRenameModal(configName, owner::refreshMetadataCaches);
                case 2 -> {
                    ConfigManager mgr = ConfigManager.getInstance();

                    mgr.deleteConfig(configName);
                    owner.refreshMetadataCaches();
                }
            }
            return true;
        }
    }
}
