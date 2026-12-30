package vorga.phazeclient.implement.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import vorga.phazeclient.implement.features.modules.hud.ArmorHud;

import java.util.ArrayList;
import java.util.List;

import static vorga.phazeclient.implement.hud.HudTextDraw.getHudTextWidth;
import static vorga.phazeclient.implement.hud.HudTextDraw.renderScaledHudTextColored;
import static vorga.phazeclient.implement.hud.HudStyle.HUD_TEXT_SIZE;

final class ArmorRenderer {
    private ArmorRenderer() {}

    private static final EquipmentSlot[] ARMOR_SLOTS = {
            EquipmentSlot.MAINHAND, EquipmentSlot.HEAD, EquipmentSlot.CHEST,
            EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.OFFHAND
    };
    private static final ItemStack[] PREVIEW_STACKS = new ItemStack[ARMOR_SLOTS.length];
    private static final net.minecraft.item.Item[] EQUIPMENT_PREVIEW = {
            Items.DIAMOND_SWORD, Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE,
            Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS, Items.SHIELD
    };

    private static final List<ItemStack> armorStacksCache = new ArrayList<>(6);
    private static final EquipmentLayout.Slots EQUIPMENT_LAYOUT = new EquipmentLayout.Slots();
    private static final List<String> armorDurabilityTextsCache = new ArrayList<>(6);
    private static final List<String> armorNamesCache = new ArrayList<>(6);

    static void clear() {
        armorStacksCache.clear();
        armorDurabilityTextsCache.clear();
        armorNamesCache.clear();
    }

    static void draw(
            DrawContext context,
            MinecraftClient client,
            ArmorHud module,
            HudFrame frame
    ) {
        if (!module.isEnabled() || client.player == null) {
            return;
        }

        clear();
        boolean names = module.itemNames.isValue();
        boolean twoLines = names && !module.labelPosition.isSelected("Top") && !module.labelPosition.isSelected("Bottom");

        int maxTextWidth = 0;
        for (int i = 0; i < ARMOR_SLOTS.length; i++) {
            EquipmentSlot slot = ARMOR_SLOTS[i];
            if (slot == EquipmentSlot.MAINHAND && !module.mainHand.isValue()) continue;
            if (slot == EquipmentSlot.OFFHAND && !module.offHand.isValue()) continue;
            ItemStack stack = client.player.getEquippedStack(slot);
            if (stack.isEmpty()) {
                if (!frame.chatEditing()) continue;
                if (PREVIEW_STACKS[i] == null) PREVIEW_STACKS[i] = new ItemStack(EQUIPMENT_PREVIEW[i]);
                stack = PREVIEW_STACKS[i];
            }
            String label = module.durabilityLabel(slot, stack);
            int labelWidth = (int) Math.ceil(getHudTextWidth(client, label, HUD_TEXT_SIZE));
            if (names) {
                String name = stack.getName().getString();
                armorNamesCache.add(name);
                labelWidth = Math.max(labelWidth, (int) Math.ceil(getHudTextWidth(client, name, HUD_TEXT_SIZE)));
                twoLines |= !label.isEmpty();
            }
            EQUIPMENT_LAYOUT.include(armorStacksCache.size(), labelWidth);
            armorStacksCache.add(stack);
            armorDurabilityTextsCache.add(label);
            maxTextWidth = Math.max(maxTextWidth, labelWidth);
        }
        List<ItemStack> stacks = armorStacksCache;
        List<String> durabilityTexts = armorDurabilityTextsCache;
        if (stacks.isEmpty() && !module.showProtection.isValue()) return;

        EquipmentLayout.Slots layout = EQUIPMENT_LAYOUT;
        layout.measure(client, module, stacks.size(), maxTextWidth, twoLines);
        HudState state = CustomHudRenderer.layout(module, frame, layout.width(), layout.height());
        float x = state.x, y = state.y, scale = module.getRenderHudScale();
        boolean rightHalf = x + state.width * 0.5f > frame.screenWidth() * 0.5f;
        context.getMatrices().pushMatrix();
        context.getMatrices().scale(frame.inverseGuiScale(), frame.inverseGuiScale());
        context.getMatrices().pushMatrix();
        context.getMatrices().translate(x, y);
        context.getMatrices().scale(scale, scale);

        HudBackground.draw(context, client, state, frame);

        for (int i = 0; i < stacks.size(); i++) {
            ItemStack stack = stacks.get(i);
            int iconX = layout.iconX(i, rightHalf);
            int iconY = layout.iconY(i);
            context.drawItem(stack, iconX, iconY);
            EquipmentLayout.drawOverlay(context, client, module, stack, iconX, iconY);
        }
        layout.drawProtection(context, client, module);
        context.getMatrices().popMatrix();

        for (int i = 0; i < stacks.size(); i++) {
            String durabilityText = durabilityTexts.get(i);
            if (names) {
                String name = armorNamesCache.get(i);
                float nameX = layout.labelX(i, rightHalf, getHudTextWidth(client, name, HUD_TEXT_SIZE));
                float nameY = layout.labelY(i) + (twoLines && durabilityText.isEmpty() ? 4 : 0);
                renderScaledHudTextColored(context, client, name, x, y, nameX, nameY, HUD_TEXT_SIZE, scale, module.textShadow.isValue(), module.textColor.getColor());
            }
            if (durabilityText.isEmpty()) continue;
            ItemStack stackForColor = stacks.get(i);
            float textWidth = getHudTextWidth(client, durabilityText, HUD_TEXT_SIZE);
            float textX = layout.labelX(i, rightHalf, textWidth);
            float textY = layout.labelY(i) + (twoLines ? 9 : 0);

            int stackMax = stackForColor.getMaxDamage();
            int stackRemaining = Math.max(0, stackMax - stackForColor.getDamage());
            int textColor = module.colorForDurability(stackRemaining, stackMax);

            renderScaledHudTextColored(context, client, durabilityText, x, y, textX, textY, HUD_TEXT_SIZE, scale, module.textShadow.isValue(), textColor);
        }
        context.getMatrices().popMatrix();
    }
}
