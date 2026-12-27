package vorga.phazeclient.implement.features.modules.overlay;

import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.setting.implement.*;

public final class BetterF3 extends Module {
    private static final BetterF3 INSTANCE = new BetterF3();
    public static BetterF3 getInstance() { return INSTANCE; }

    public final MultiSelectSetting sectionToggles = new MultiSelectSetting("Sections", "Select the information shown in F3")
            .value("Version", "FPS", "Server", "Coordinates", "Facing", "Biome", "Light", "Chunk", "Dimension",
                    "Entities", "Sounds", "Particles", "Day", "Render Distance", "Post Effect", "Bandwidth", "Time",
                    "GPU", "Memory", "System", "Target Block", "Target Fluid", "Target Entity")
            .selected("Version", "FPS", "Server", "Coordinates", "Facing", "Biome", "Light", "Chunk", "Entities",
                    "Sounds", "Particles", "Day", "Render Distance", "GPU", "Memory", "System", "Target Block", "Target Fluid", "Target Entity");
    public final BooleanSetting clientBrand = toggle("Client Brand", "Show the game client brand", false, "Version");
    public final BooleanSetting worldName = toggle("World Name", "Show the save name alongside coordinates", true, "Coordinates");
    public final BooleanSetting region = toggle("Region File", "Include the region file containing this chunk", false, "Chunk");
    public final BooleanSetting simulation = toggle("Simulation Distance", "Include the simulation distance", true, "Render Distance");
    public final BooleanSetting mood = toggle("Mood", "Show current ambient mood", false, "Sounds");
    public final BooleanSetting properties = toggle("Block Properties", "Show block state properties", true, "Target Block");
    public final BooleanSetting tags = toggle("Block Tags", "Show matching block tags", false, "Target Block");
    public final BooleanSetting fluidProperties = toggle("Fluid Properties", "Show fluid state properties", true, "Target Fluid");
    public final BooleanSetting fluidTags = toggle("Fluid Tags", "Show matching fluid tags", false, "Target Fluid");
    public final BooleanSetting emptyFluid = toggle("Empty Fluid", "Include empty fluid states", false, "Target Fluid");
    public final MultiSelectSetting charts = new MultiSelectSetting("Charts", "Live readings from the client")
            .value("FPS", "Ping", "RAM", "GPU", "Bandwidth").selected();
    public final BooleanSetting maxRam = new BooleanSetting("Align to Max RAM", "Use the JVM heap limit for the RAM chart").setValue(true)
            .visible(() -> charts.isSelected("RAM"));
    public final BooleanSetting alwaysShow = new BooleanSetting("Always Show", "Keep the overlay visible outside F3").setValue(false);
    public final BooleanSetting autoAlign = new BooleanSetting("Auto Align", "Align each column to its nearest edge").setValue(true);
    public final SelectSetting alignment = new SelectSetting("Alignment", "Text alignment inside each column")
            .value("Left", "Center", "Right").selected("Left").visible(() -> !autoAlign.isValue());
    public final BooleanSetting colorCoding = new BooleanSetting("Color Coding", "Use different label colors for each group").setValue(true);
    public final BooleanSetting compactMode = new BooleanSetting("Compact Mode", "Collapse gaps between groups").setValue(false);
    public final BooleanSetting textShadow = new BooleanSetting("Text Shadow", "Draw a shadow behind text").setValue(true);
    public final BooleanSetting background = new BooleanSetting("Background", "Draw a background behind each line").setValue(true);
    public final ColorSetting backgroundColor = new ColorSetting("Background Color", "Background for each line").value(0x55000000).visible(background::isValue);
    public final ColorSetting textColor = new ColorSetting("Text Color", "Color of debug values").value(-1).noAlpha();
    public final ColorSetting labelColor = new ColorSetting("Label Color", "Color of debug labels").value(0xFFAAB7C9).noAlpha().visible(() -> !colorCoding.isValue());
    public final ColorSetting gameColor = groupColor("Game", 0xFFE90A44);
    public final ColorSetting playerColor = groupColor("Player", 0xFF29D318);
    public final ColorSetting worldColor = groupColor("World", 0xFF0088FF);
    public final ColorSetting systemColor = groupColor("System", 0xFF912BD9);
    public final ColorSetting targetColor = groupColor("Target", 0xFFFBA900);
    public final ValueSetting enter = duration("Enter Duration", .25F);
    public final ValueSetting exit = duration("Exit Duration", .05F);

    public final BooleanSetting onlyMovers = new BooleanSetting("Only Movers in F3", "Show unpinned sections in the chat editor only while F3 is open").setValue(true);

    final Panel game = new Panel("Game Info", "Top Left", 0, gameColor, "Version", "FPS", "Server", "Bandwidth", "Time");
    final Panel player = new Panel("Player Info", "Top Left", 36, playerColor, "Biome", "Coordinates", "Facing", "Light", "Chunk", "Dimension");
    final Panel world = new Panel("World Info", "Top Left", 117, worldColor, "Entities", "Sounds", "Particles", "Day", "Render Distance", "Post Effect");
    final Panel system = new Panel("System Specs", "Top Right", 0, systemColor, "GPU", "Memory", "System");
    final Panel target = new Panel("Target Info", "Top Right", 81, targetColor, "Target Block", "Target Fluid", "Target Entity");
    final Panel graphs = new Panel("Performance Charts", "Bottom Left", 40, null);
    final Panel[] panels = {game, player, world, system, target, graphs,
            new Panel("Custom Section 1", "Top Center", 0, labelColor),
            new Panel("Custom Section 2", "Bottom Center", 40, labelColor)};

    final class Panel {
        final GroupSetting settings;
        final SelectSetting anchor, align;
        final ValueSetting x, y;
        final BooleanSetting pinned, custom, style, shadow, backdrop;
        final ColorSetting fill, label, value, tint;
        final MultiSelectSetting fields;
        final BetterF3Layout.Slide slide = new BetterF3Layout.Slide();

        Panel(String title, String edge, int offset, ColorSetting tint, String... defaults) {
            this.tint = tint;
            boolean extra = defaults.length == 0 && tint != null;
            settings = new GroupSetting(title, "Configure this part of F3. Drag it in chat to reposition it.").setValue(!extra);
            pinned = new BooleanSetting("Always Show", "Keep this section visible after closing F3").setValue(false);
            anchor = new SelectSetting("Anchor", "Screen edge used for layout and animation")
                    .value("Top Left", "Top Center", "Top Right", "Bottom Left", "Bottom Center", "Bottom Right").selected(edge);
            align = new SelectSetting("Alignment", "Align rows inside this section")
                    .value("Global", "Auto", "Left", "Center", "Right").selected("Global");
            x = new ValueSetting("X Offset", "Horizontal distance from the anchor").range(-2048, 2048).step(1).setValue(0);
            y = new ValueSetting("Y Offset", "Vertical distance from the anchor").range(0, 2048).step(1).setValue(offset);
            settings.settings(pinned, anchor, x, y);
            custom = new BooleanSetting("Custom Elements", "Choose these rows independently of Sections").setValue(extra);
            fields = new MultiSelectSetting("Elements", "Show these rows in this section")
                    .value(sectionToggles.getList().toArray(String[]::new)).selected(defaults).visible(custom::isValue);
            if (tint != null) {
                settings.settings(align);
                if (!extra) settings.settings(custom);
                settings.settings(fields);
            }
            style = new BooleanSetting("Override Display Options", "Use separate colors, shadow and background").setValue(false);
            shadow = new BooleanSetting("Text Shadow", "Draw text shadows").setValue(true).visible(style::isValue);
            backdrop = new BooleanSetting("Background", "Draw a background").setValue(true).visible(style::isValue);
            fill = new ColorSetting("Background Color", "Color behind the text").value(0x55000000).visible(() -> style.isValue() && backdrop.isValue());
            label = new ColorSetting("Label Color", "Color of field names").value(tint == null ? -1 : tint.getColor()).visible(style::isValue);
            value = new ColorSetting("Value Color", "Color of field values").value(-1).visible(style::isValue);
            settings.settings(style, shadow, backdrop, fill, label, value);
        }

        boolean accepts(Panel source, String name) {
            return custom.isValue() ? fields.isSelected(name) : source == this && sectionToggles.isSelected(name);
        }

        String alignmentFor(String edge) {
            if (align.isSelected("Global")) {
                if (!autoAlign.isValue()) return alignment.getSelected();
            } else if (!align.isSelected("Auto")) return align.getSelected();
            return edge.substring(edge.indexOf(' ') + 1);
        }

        int labelTint() {
            if (style.isValue()) return label.getColor();
            if (tint == null) return textColor.getColor();
            return (colorCoding.isValue() ? tint : labelColor).getColor();
        }
        int valueTint() { return (style.isValue() ? value : textColor).getColor(); }
        int backgroundTint() {
            if (style.isValue()) return backdrop.isValue() ? fill.getColor() : 0;
            return background.isValue() ? backgroundColor.getColor() : 0;
        }
        boolean hasShadow() { return (style.isValue() ? shadow : textShadow).isValue(); }
    }

    private BetterF3() {
        super("better_f3", "Better F3", ModuleCategory.OTHER);
        sectionToggles.setFullWidth(true);
        charts.setFullWidth(true);
        setup(new SectionSetting("General"), alwaysShow, onlyMovers, compactMode, autoAlign, alignment,
                new SectionSetting("Sections"), sectionToggles, clientBrand, worldName, region, simulation, mood,
                new SectionSetting("Target Details"), properties, tags, fluidProperties, fluidTags, emptyFluid,
                new SectionSetting("Performance"), charts, maxRam,
                new SectionSetting("Animation"), enter, exit,
                new SectionSetting("Style"), textShadow, textColor, background, backgroundColor,
                new SectionSetting("Label Colors"), colorCoding, labelColor, gameColor, playerColor,
                worldColor, systemColor, targetColor, new SectionSetting("Section Layout"));
        pair(alwaysShow, onlyMovers);
        pair(compactMode, autoAlign);
        pair(properties, tags);
        pair(fluidProperties, fluidTags);
        pair(enter, exit);
        pair(textShadow, textColor);
        pair(background, backgroundColor);
        pair(colorCoding, labelColor);
        pair(gameColor, playerColor);
        pair(worldColor, systemColor);
        for (Panel panel : panels) setup(panel.settings);
    }

    boolean shows(String name) {
        if (sectionToggles.isSelected(name)) return true;
        for (Panel panel : panels) {
            if (panel.settings.isValue() && panel.custom.isValue() && panel.fields.isSelected(name)) return true;
        }
        return false;
    }
    @Override public void deactivate() { BetterF3Renderer.reset(this); }
    private BooleanSetting toggle(String name, String description, boolean initial, String section) {
        return new BooleanSetting(name, description).setValue(initial).visible(() -> shows(section));
    }
    private ColorSetting groupColor(String group, int initial) {
        return new ColorSetting(group + " Label Color", "Labels in the " + group + " group").value(initial).noAlpha().visible(colorCoding::isValue);
    }
    private static ValueSetting duration(String name, float seconds) {
        return new ValueSetting(name, "Slide animation in seconds").range(0F, 1F).step(.01F).setValue(seconds);
    }
    @Override public String getDescription() { return "Configurable debug columns and live performance charts"; }
    @Override public String getIcon() { return "better_f3.png"; }
    @Override public float getIconSize() { return 21.0F; }
}
