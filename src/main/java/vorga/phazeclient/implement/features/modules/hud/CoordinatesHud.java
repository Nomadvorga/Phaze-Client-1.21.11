package vorga.phazeclient.implement.features.modules.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.BindSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ColorSetting;
import vorga.phazeclient.api.feature.module.setting.implement.MultiSelectSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SelectSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ValueSetting;
import vorga.phazeclient.implement.features.modules.other.StreamerMode;

import java.util.LinkedHashMap;
import java.util.Map;

public final class CoordinatesHud extends RectHudModule {
    private static final CoordinatesHud INSTANCE = new CoordinatesHud();

    @FunctionalInterface
    public interface BooleanLike {
        boolean isValue();
    }

    public final BooleanSetting horizontal = new BooleanSetting("Horizontal", "Display coordinates on one line").setValue(false);
    public final MultiSelectSetting displayItems = new MultiSelectSetting(
            "Display Items",
            "Pick which coordinate rows the HUD should show"
    ).value(
            "Show X",
            "Show Y",
            "Show Z",
            "Show Chunk",
            "Show Biome",
            "Show Direction",
            "Show Axis Signs"
    ).selected(
            "Show X",
            "Show Y",
            "Show Z",
            "Show Chunk",
            "Show Biome",
            "Show Direction",
            "Show Axis Signs"
    );
    public final BooleanLike showX = () -> displayItems.isSelected("Show X");
    public final BooleanLike showY = () -> displayItems.isSelected("Show Y");
    public final BooleanLike showZ = () -> displayItems.isSelected("Show Z");
    public final BooleanLike showChunk = () -> displayItems.isSelected("Show Chunk");
    public final BooleanLike showBiome = () -> displayItems.isSelected("Show Biome");
    public final BooleanLike showDirection = () -> displayItems.isSelected("Show Direction");
    public final BooleanLike showAxisSigns = () -> displayItems.isSelected("Show Axis Signs");

    public final BooleanSetting decimalCoordinates = new BooleanSetting("Decimal Coordinates", "Keep up to two decimal places").setValue(false);
    public final BindSetting copyCoords = new BindSetting("Copy Coordinates", "Copy the current position to the clipboard").setKey(GLFW.GLFW_KEY_UNKNOWN);
    public final BooleanSetting presetBiomeColor = new BooleanSetting("Preset Biome Color", "Tint biome names by biome type").setValue(true).visible(showBiome::isValue);
    public final ColorSetting xSignColor = new ColorSetting("X Sign Color", "Color of the east or west sign").value(-1).noAlpha()
            .visible(() -> showDirection.isValue() && showAxisSigns.isValue());
    public final ColorSetting zSignColor = new ColorSetting("Z Sign Color", "Color of the north or south sign").value(-1).noAlpha()
            .visible(() -> showDirection.isValue() && showAxisSigns.isValue());
    public final ColorSetting coordinateLabelColor = new ColorSetting("Coordinate Label Color", "Default label color").value(-1).noAlpha();
    public final BooleanSetting moveRows = new BooleanSetting("Move Rows Individually", "Adjust each row's position inside the panel").setValue(false);
    public final BooleanSetting separateColors = new BooleanSetting("Individual Row Colors", "Override the label and value colors for each row").setValue(false);
    public final MultiSelectSetting labels = new MultiSelectSetting("Show Labels", "Select the labels to show beside the values")
            .value("X", "Y", "Z", "C", "Biome").selected("X", "Y", "Z", "C", "Biome");
    public final SelectSetting currentRow = new SelectSetting("Edit Row", "Choose a row to adjust")
            .value("X", "Y", "Z", "C", "Biome", "Facing").selected("X").visible(() -> moveRows.isValue() || separateColors.isValue());
    private final Map<String, RowOptions> rowOptions = new LinkedHashMap<>();

    private record RowOptions(ValueSetting x, ValueSetting y, ColorSetting label, ColorSetting value) {}

    private void addRowOptions(String row) {
        ValueSetting x = new ValueSetting(row + " Left Inset", "Move this row right").range(0, 240).setValue(0)
                .visible(() -> moveRows.isValue() && currentRow.isSelected(row));
        ValueSetting y = new ValueSetting(row + " Top Inset", "Move this row down").range(0, 180).setValue(0)
                .visible(() -> moveRows.isValue() && currentRow.isSelected(row));
        ColorSetting label = new ColorSetting(row + " Label Color", "Row label").value(-1).noAlpha()
                .visible(() -> separateColors.isValue() && currentRow.isSelected(row) && labels.isSelected(row));
        ColorSetting value = new ColorSetting(row + " Value Color", "Row value").value(-1).noAlpha()
                .visible(() -> separateColors.isValue() && currentRow.isSelected(row) && !(row.equals("Biome") && presetBiomeColor.isValue()));
        rowOptions.put(row, new RowOptions(x, y, label, value));
        setup(x, y);
        pair(x, y);
        if (row.equals("Facing")) {
            setup(value);
        } else {
            setup(label, value);
            pair(label, value);
        }
    }

    public int offsetX(String row) { return moveRows.isValue() ? rowOptions.get(row).x().getInt() : 0; }
    public int offsetY(String row) { return moveRows.isValue() ? rowOptions.get(row).y().getInt() : 0; }
    public int labelColorFor(String row) { return (separateColors.isValue() ? rowOptions.get(row).label() : coordinateLabelColor).getColor(); }
    public int valueColorFor(String row) { return (separateColors.isValue() ? rowOptions.get(row).value() : textColor).getColor(); }

    public String coordinate(double value) {
        if (!decimalCoordinates.isValue()) return Integer.toString((int) Math.floor(value));
        return Double.toString((long) (value * 100) / 100.0);
    }

    public void onCopyKey(int key, int action) {
        if (action != GLFW.GLFW_PRESS || key == GLFW.GLFW_KEY_UNKNOWN || key != copyCoords.getKey() || !isEnabled()) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.currentScreen != null || client.player == null || client.world == null || StreamerMode.getInstance().isHideCoordinatesEnabled()) return;
        client.keyboard.setClipboard("X: " + coordinate(client.player.getX()) + " Y: " + coordinate(client.player.getY())
                + " Z: " + coordinate(client.player.getZ()));
        client.player.sendMessage(Text.literal("Coordinates copied"), true);
    }

    public static CoordinatesHud getInstance() {
        return INSTANCE;
    }

    private CoordinatesHud() {
        super("coordinates_hud", "Coordinates", ModuleCategory.HUD, 22.0f, 124.0f, 1.0f, PanelStyle.CHAT_AWARE);
        coordinateLabelColor.visible(() -> !separateColors.isValue());
        setup(new SectionSetting("Coordinates"), displayItems, horizontal, decimalCoordinates, copyCoords,
                new SectionSetting("Labels"), labels, coordinateLabelColor, presetBiomeColor, xSignColor, zSignColor,
                new SectionSetting("Row Settings"), moveRows, separateColors, currentRow);
        pair(horizontal, decimalCoordinates);
        pair(xSignColor, zSignColor);
        pair(moveRows, separateColors);
        for (String row : currentRow.getList()) addRowOptions(row);
    }

    @Override
    public String getDescription() {
        return "Shows position, chunk, biome, and direction";
    }

    @Override
    public String getIcon() {
        return "coordinates_hud.png";
    }

    @Override
    public float getIconSize() {
        return 21.0F;
    }
}
