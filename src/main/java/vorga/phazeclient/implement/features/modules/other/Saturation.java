package vorga.phazeclient.implement.features.modules.other;

import net.fabricmc.fabric.api.client.rendering.v1.TooltipComponentCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.tooltip.TooltipComponent;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.FoodComponent;
import net.minecraft.entity.effect.StatusEffectCategory;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.consume.ApplyEffectsConsumeEffect;
import net.minecraft.item.tooltip.TooltipData;
import net.minecraft.util.Identifier;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SelectSetting;
import vorga.phazeclient.helpers.TextureHelper;
import vorga.phazeclient.implement.features.modules.hud.HudContent;
import vorga.phazeclient.implement.features.modules.hud.RectHudModule;

public final class Saturation extends RectHudModule implements HudContent {
    private static final Saturation INSTANCE = new Saturation();
    public static Saturation getInstance() { return INSTANCE; }

    public final BooleanSetting overlay = new BooleanSetting("Saturation Overlay", "Draw current saturation on the hunger bar").setValue(true);
    public final BooleanSetting foodTooltip = new BooleanSetting("Food Tooltip", "Display nutrition and saturation in food tooltips").setValue(true);
    public final BooleanSetting heldHunger = new BooleanSetting("Held Item Hunger", "Preview how much hunger a held food restores").setValue(true);
    public final BooleanSetting heldSaturation = new BooleanSetting("Held Item Saturation", "Preview the saturation restored after eating").setValue(true);
    public final BooleanSetting numberHud = new BooleanSetting("Saturation Number", "Show saturation in a movable text panel").setValue(false);
    public final SelectSetting style = new SelectSetting("Style", "Saturation bar style")
            .value("Yellow Bar", "Second Hunger Bar").selected("Yellow Bar")
            .visible(() -> overlay.isValue() || heldSaturation.isValue());

    private int pulseStart = Integer.MIN_VALUE;

    private Saturation() {
        super("saturation", "Saturation", 0, 0, 1);
        settings().remove(showBrackets);
        settings().remove(bracketColor);
        setupTextPanel(40, 62);
        style.setFullWidth(true);
        setup(new SectionSetting("Food"), overlay, numberHud, style, foodTooltip,
                new SectionSetting("Held Item"), heldHunger, heldSaturation);
        pair(overlay, numberHud);
        pair(heldHunger, heldSaturation);
        TooltipComponentCallback.EVENT.register(data -> data instanceof FoodTooltip food ? food : null);
    }

    @Override public String getDescription() { return "Displays saturation and previews the effect of eating food"; }
    @Override public String getIcon() { return "saturation.png"; }
    @Override public float getIconSize() { return 21.0F; }
    @Override public boolean isCanBind() { return false; }

    private String value(MinecraftClient client, boolean editing) {
        return editing ? "0" : Integer.toString((int) Math.ceil(client.player.getHungerManager().getSaturationLevel()));
    }

    @Override public Bounds measure(MinecraftClient client, boolean editing) {
        if (!editing && (!numberHud.isValue() || client.player == null)) return null;
        return new Bounds((int) Math.ceil(textPanelWidth(client.textRenderer.getWidth(value(client, editing)))),
                (int) Math.ceil(textPanelHeight(client.textRenderer.fontHeight)));
    }

    @Override public void paint(DrawContext context, MinecraftClient client, boolean editing) {
        Bounds box = measure(client, editing);
        if (box == null) return;
        String text = value(client, editing);
        context.drawText(client.textRenderer, text, (box.width() - client.textRenderer.getWidth(text)) / 2,
                (box.height() - client.textRenderer.fontHeight + 1) / 2, textColor.getColor(), textShadow.isValue());
    }

    public boolean secondBar() { return "Second Hunger Bar".equals(style.getSelected()); }

    private static ItemStack heldFood(PlayerEntity player) {
        ItemStack stack = player.isUsingItem() ? player.getActiveItem() : player.getMainHandStack();
        return stack.contains(DataComponentTypes.FOOD) ? stack : player.getOffHandStack();
    }

    private static boolean harmful(ItemStack stack) {
        var consumable = stack.get(DataComponentTypes.CONSUMABLE);
        if (consumable == null) return false;
        for (var effect : consumable.onConsumeEffects()) {
            if (effect instanceof ApplyEffectsConsumeEffect applied) {
                for (var status : applied.effects()) {
                    if (status.getEffectType().value().getCategory() == StatusEffectCategory.HARMFUL) return true;
                }
            }
        }
        return false;
    }

    public boolean needsSecondRow(PlayerEntity player) {
        if (!isEnabled() || !secondBar() || player.hasVehicle()) return false;
        if (overlay.isValue() && player.getHungerManager().getSaturationLevel() > 0) return true;
        FoodComponent food = heldFood(player).get(DataComponentTypes.FOOD);
        return heldSaturation.isValue() && food != null && food.saturation() > 0 && player.canConsume(food.canAlwaysEat());
    }

    public void drawBars(DrawContext context, PlayerEntity player, int ticks) {
        if (player.hasVehicle()) return;
        var hunger = player.getHungerManager();
        float current = hunger.getSaturationLevel();
        int right = context.getScaledWindowWidth() / 2 + 91;
        int y = context.getScaledWindowHeight() - 39;
        boolean second = secondBar();
        if (overlay.isValue()) drawSaturation(context, right, y, 0, current, -1, second);
        ItemStack stack = heldFood(player);
        FoodComponent food = stack.get(DataComponentTypes.FOOD);
        if (food == null || !player.canConsume(food.canAlwaysEat())) {
            pulseStart = Integer.MIN_VALUE;
            return;
        }
        if (pulseStart == Integer.MIN_VALUE || ticks < pulseStart) pulseStart = ticks;
        int phase = (ticks - pulseStart + 4) % 32;
        int opacity = Math.clamp(12 - Math.abs(16 - phase), 0, 8);
        if (opacity == 0) return;
        int tint = (Math.round(0.65F * 255 * opacity / 8) << 24) | 0xFFFFFF;
        int start = hunger.getFoodLevel();
        int end = start + Math.clamp(food.nutrition(), 0, 20 - start);
        if (heldHunger.isValue() && start < end) {
            boolean bad = harmful(stack);
            for (int i = start / 2; i * 2 < end; i++) {
                drawFood(context, right - 9 - i * 8, y, end - i * 2, bad, tint);
            }
        }
        if (heldSaturation.isValue()) {
            drawSaturation(context, right, y, current, Math.min(end, current + food.saturation()), tint, second);
        }
    }

    private static void drawSaturation(DrawContext context, int right, int y, float start, float end, int tint, boolean second) {
        if (start >= end) return;
        for (int i = Math.max(0, (int) (start / 2)); i < 10 && i * 2 < end; i++) {
            int x = right - 9 - i * 8;
            float points = end - 2 * i;
            if (second) drawFood(context, x, y - 10, points, false, tint);
            else drawOutline(context, x, y, points, tint);
        }
    }

    private static void drawFood(DrawContext context, int x, int y, float points, boolean bad, int tint) {
        Identifier bg = bad ? TextureHelper.FOOD_EMPTY_HUNGER_TEXTURE : TextureHelper.FOOD_EMPTY_TEXTURE;
        Identifier icon = TextureHelper.getFoodTexture(bad, points > 1 ? TextureHelper.FoodType.FULL : TextureHelper.FoodType.HALF);
        context.drawGuiTexture(RenderPipelines.GUI_TEXTURED, bg, x, y, 9, 9, tint);
        context.drawGuiTexture(RenderPipelines.GUI_TEXTURED, icon, x, y, 9, 9, tint);
    }

    private static void drawOutline(DrawContext context, int x, int y, float points, int tint) {
        int tile = points >= 2 ? 3 : points > 1 ? 2 : points > 0.5F ? 1 : 0;
        context.drawTexture(RenderPipelines.GUI_TEXTURED, TextureHelper.MOD_ICONS, x, y, tile * 9, 0, 9, 9, 256, 256, tint);
    }

    public TooltipData tooltip(ItemStack stack) {
        if (!isEnabled() || !foodTooltip.isValue()) return null;
        var lore = stack.get(DataComponentTypes.LORE);
        if (lore != null && !lore.lines().isEmpty()) return null;
        FoodComponent food = stack.get(DataComponentTypes.FOOD);
        if (food == null || food.nutrition() <= 0) return null;
        return new FoodTooltip(food, harmful(stack));
    }

    private record FoodTooltip(FoodComponent food, boolean bad) implements TooltipData, TooltipComponent {
        private static int icons(float points) { return (int) Math.ceil(points * 0.5); }
        private static boolean condensed(int count) { return count <= 0 || count > 10; }
        private static int width(TextRenderer font, int count) {
            return condensed(count) ? 10 + font.getWidth("x" + count) : count * 9;
        }
        public int getWidth(TextRenderer font) {
            return Math.max(width(font, icons(food.nutrition())), width(font, icons(food.saturation())));
        }
        public int getHeight(TextRenderer font) { return 20; }
        public void drawItems(TextRenderer font, int x, int y, int w, int h, DrawContext context) {
            row(context, font, x, y, food.nutrition(), true);
            row(context, font, x, y + 10, food.saturation(), false);
        }
        private void row(DrawContext context, TextRenderer font, int x, int y, float points, boolean hunger) {
            int count = icons(points);
            if (condensed(count)) {
                context.drawText(font, "x" + count, x + 10, y, 0xFFAAAAAA, false);
                count = 1;
            }
            for (int i = 0; i < count; i++) {
                int left = x + (count - 1 - i) * 9;
                if (hunger) drawFood(context, left, y, points - i * 2, bad, -1);
                else drawOutline(context, left, y, points - i * 2, points == 0 ? 0x80FFFFFF : -1);
            }
        }
    }
}
