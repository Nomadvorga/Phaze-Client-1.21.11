package vorga.phazeclient.implement.features.modules.hud;

import net.minecraft.entity.player.PlayerEntity;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ColorSetting;
import vorga.phazeclient.api.feature.module.setting.implement.MultiSelectSetting;
import vorga.phazeclient.implement.cosmetics.CosmeticsState;
import vorga.phazeclient.implement.cosmetics.CosmeticsSyncService;
import vorga.phazeclient.implement.features.modules.client.Theme;
import vorga.phazeclient.api.feature.module.setting.implement.ValueSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;

public final class WailaHud extends RectHudModule {
    private static final WailaHud INSTANCE = new WailaHud();

    @FunctionalInterface
    public interface BooleanLike {
        boolean isValue();
    }

    public static WailaHud getInstance() {
        return INSTANCE;
    }

    public final SectionSetting infoSection = new SectionSetting("Info Display");
    public final MultiSelectSetting infoItems = new MultiSelectSetting(
            "Info Items",
            "Pick which WAILA info blocks should appear"
    ).value(
            "Show Icon",
            "Show Correct Tool",
            "Show Coordinates",
            "Show Break Time",
            "Always Show",
            "Show Entities"
    ).selected(
            "Show Icon",
            "Show Correct Tool",
            "Show Coordinates",
            "Show Break Time",
            "Always Show",
            "Show Entities"
    );
    public final BooleanLike showIcon = () -> infoItems.isSelected("Show Icon");
    public final BooleanLike showCorrectTool = () -> infoItems.isSelected("Show Correct Tool");
    public final BooleanLike showCoordinates = () -> infoItems.isSelected("Show Coordinates");
    public final BooleanLike showBreakTime = () -> infoItems.isSelected("Show Break Time");
    public final BooleanLike alwaysShow = () -> infoItems.isSelected("Always Show");
    public final BooleanLike showEntities = () -> infoItems.isSelected("Show Entities");

    public final ValueSetting horizontalPadding = new ValueSetting("Horizontal Padding", "Left and right inset").range(1, 10).setValue(3);
    public final ValueSetting verticalPadding = new ValueSetting("Vertical Padding", "Top and bottom inset").range(1, 10).setValue(3);

    public final BooleanSetting showLightLevel = new BooleanSetting("Show Light Level", "Show light just above the targeted block").setValue(false);
    public final BooleanSetting showCosmetics = new BooleanSetting("Show Cosmetics", "List visible Phaze cosmetics worn by a targeted player")
            .setValue(true).visible(showEntities::isValue);
    public final BooleanSetting showCompanions = new BooleanSetting("Show Companions", "Show the targeted player's Phaze pet")
            .setValue(true).visible(showEntities::isValue);
    public final ColorSetting coordinatesColor = new ColorSetting("Coordinates Color", "Block position").value(-1).noAlpha().visible(showCoordinates::isValue);
    public final ColorSetting toolColor = new ColorSetting("Tool Color", "Preferred mining tool").value(-1).noAlpha().visible(showCorrectTool::isValue);
    public final ColorSetting breakTimeColor = new ColorSetting("Break Time Color", "Estimated mining time").value(-1).noAlpha().visible(showBreakTime::isValue);
    public final ColorSetting lightColor = new ColorSetting("Light Level Color", "Block and sky light").value(-1).noAlpha().visible(showLightLevel::isValue);

    public void appendCosmetics(StringBuilder result, PlayerEntity player) {
        if (!showCosmetics.isValue() && !showCompanions.isValue()) return;
        for (CosmeticsState.CosmeticType type : CosmeticsState.CosmeticType.values()) {
            boolean pet = type == CosmeticsState.CosmeticType.PET;
            if (!(pet ? showCompanions : showCosmetics).isValue() || Theme.getInstance().hidesOtherCosmetic(type)) continue;
            String id = CosmeticsSyncService.getInstance().selectionFor(player.getUuid(), type);
            if (id != null && !id.isBlank() && !CosmeticsState.NONE.equalsIgnoreCase(id)) {
                result.append(pet ? "\nPet: " : "\nCosmetic: ").append(CosmeticsState.displayNameFor(id));
            }
        }
    }

    public int lineColor(String line) {
        if (line.startsWith("(")) return coordinatesColor.getColor();
        if (line.startsWith("Correct Tool: ")) return toolColor.getColor();
        if (line.startsWith("Break Time: ")) return breakTimeColor.getColor();
        if (line.startsWith("Light: ")) return lightColor.getColor();
        return textColor.getColor();
    }

    private WailaHud() {
        super("waila_hud", "Waila", 22.0f, 544.0f, 1.0f);
        settings().remove(showBrackets);
        settings().remove(bracketColor);
        setup(infoSection, infoItems, showLightLevel, lightColor,
                new SectionSetting("Players"), showCosmetics, showCompanions,
                new SectionSetting("Block Colors"), coordinatesColor, toolColor, breakTimeColor,
                new SectionSetting("Padding"), horizontalPadding, verticalPadding);
        pair(showLightLevel, lightColor);
        pair(toolColor, breakTimeColor);
        pair(horizontalPadding, verticalPadding);
    }

    @Override
    public String getDescription() {
        return "Shows block/entity info when targeting";
    }

    @Override
    public String getIcon() {
        return "waila.png";
    }

    @Override
    public float getIconSize() {
        return 21.0F;
    }
}
