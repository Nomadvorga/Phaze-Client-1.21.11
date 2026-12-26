package vorga.phazeclient.implement.features.modules.hud;

import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import vorga.phazeclient.api.feature.module.setting.Setting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public final class TabEditorChecks {
    private static int checks;

    public static void main(String[] args) {
        TabEditor tab = TabEditor.getInstance();
        layout(tab);
        defaults(tab);
        visibility(tab);
        pingColors(tab);
        names();
        nametagPing();
        totemLabels();
        System.out.println("Tab Editor checks passed: " + checks);
    }

    private static void layout(TabEditor tab) {
        expect(tab.getVisibleName().equals("Tab Editor") && tab.getIdentifier().equals("tab_hud"),
                "renamed module keeps its identifier");
        Setting headerAndFooter = tab.get("Header and Footer");
        Setting pingColors = tab.get("Ping Colors");
        expect(headerAndFooter instanceof SectionSetting && pingColors instanceof SectionSetting, "dedicated header and ping color sections");
        expect(tab.settings().equals(List.of(
                tab.generalSection, tab.toggleTab, tab.tabKey, tab.displayPlayerHead, tab.badgeOnRight, tab.hideNpcs, tab.moveSelfToTop,
                headerAndFooter, tab.disableHeader, tab.headerColor, tab.disableFooter, tab.footerColor,
                tab.colorSection, tab.backgroundColor, tab.usePingColorForRow, tab.rowColor,
                tab.nameSection, tab.nameShadow, tab.textColor, tab.highlightOwnName, tab.tabNameColor,
                tab.pingSection, tab.hidePing, tab.hidePingOver500, tab.numericPing, tab.pingNumberShadow, tab.dynamicPingNumber, tab.pingNumberColor,
                pingColors, tab.lowPingColor, tab.mediumPingColor, tab.highPingColor, tab.extremePingColor)), "settings order");
        for (Setting section : List.of(tab.generalSection, headerAndFooter, tab.colorSection, tab.nameSection, tab.pingSection, pingColors)) {
            expect(section.isFullWidth(), "full-width section: " + section.getRawName());
        }
        paired(tab.toggleTab, tab.tabKey);
        paired(tab.displayPlayerHead, tab.badgeOnRight);
        paired(tab.hideNpcs, tab.moveSelfToTop);
        paired(tab.disableHeader, tab.headerColor);
        paired(tab.disableFooter, tab.footerColor);
        expect(!TabEditor.getInstance().settingLayout().shareRow(tab.backgroundColor, tab.usePingColorForRow), "list background occupies its own row");
        paired(tab.usePingColorForRow, tab.rowColor);
        paired(tab.nameShadow, tab.textColor);
        paired(tab.highlightOwnName, tab.tabNameColor);
        paired(tab.hidePing, tab.hidePingOver500);
        expect(tab.settings().stream().noneMatch(s -> s.getRawName().contains("Round")), "no corner rounding");
    }

    private static void paired(Setting left, Setting right) {
        expect(left.isVisible() && right.isVisible() && TabEditor.getInstance().settingLayout().shareRow(left, right),
                left.getRawName() + " shares its row with " + right.getRawName());
    }

    private static void defaults(TabEditor tab) {
        expect(!tab.toggleTab.isValue() && tab.displayPlayerHead.isValue()
                && !tab.disableHeader.isValue() && !tab.disableFooter.isValue(), "general defaults");
        expect(tab.lowPingColor.getColor() == 0xFF55FF55 && tab.mediumPingColor.getColor() == 0xFFFFFF55
                && tab.highPingColor.getColor() == 0xFFFF5555 && tab.extremePingColor.getColor() == 0xFFAA0000,
                "ping colour defaults");
        expect((tab.tabNameColor.getColor() & 0xFFFFFF) == 0xFF5555, "own name defaults to red");
    }

    private static void visibility(TabEditor tab) {
        tab.disableHeader.setValue(true);
        expect(!tab.headerColor.isVisible() && tab.footerColor.isVisible(), "disabled header hides its colour");
        expect(!TabEditor.getInstance().settingLayout().shareRow(tab.disableHeader, tab.disableFooter), "single header toggle does not pair across controls");
        paired(tab.disableFooter, tab.footerColor);
        tab.disableHeader.setValue(false);
        tab.disableFooter.setValue(true);
        expect(!tab.footerColor.isVisible() && tab.headerColor.isVisible(), "disabled footer hides its colour");
        tab.disableFooter.setValue(false);
        tab.highlightOwnName.setValue(false);
        expect(!tab.tabNameColor.isVisible(), "own name color follows highlighting");
        tab.highlightOwnName.reset();
        paired(tab.highlightOwnName, tab.tabNameColor);
        tab.hidePing.setValue(true);
        expect(!tab.hidePingOver500.isVisible() && !tab.numericPing.isVisible(), "hidden ping disables threshold and numeric controls");
        expect(!tab.pingNumberShadow.isVisible() && !tab.dynamicPingNumber.isVisible() && !tab.pingNumberColor.isVisible(),
                "hidden ping leaves only the Hide Ping toggle");
        tab.hidePing.reset();
        paired(tab.hidePing, tab.hidePingOver500);
        tab.usePingColorForRow.setValue(true);
        expect(!tab.rowColor.isVisible(), "ping-coloured rows hide Row Color");
        paired(tab.lowPingColor, tab.mediumPingColor);
        paired(tab.highPingColor, tab.extremePingColor);
        tab.usePingColorForRow.setValue(false);
        expect(tab.rowColor.isVisible(), "Row Color returns");
        expect(!tab.showsNumericPing() && !tab.pingNumberShadow.isVisible(), "signal bars hide number controls");
        tab.numericPing.setValue(true);
        expect(tab.showsNumericPing() && tab.pingNumberShadow.isVisible(), "numeric mode shows shadow");
        paired(tab.numericPing, tab.pingNumberShadow);
        tab.dynamicPingNumber.setValue(false);
        expect(tab.pingNumberColor.isVisible() && tab.pingTextColor(200) == tab.pingNumberColor.getColor(), "fixed color is used");
        paired(tab.dynamicPingNumber, tab.pingNumberColor);
        expect(!tab.lowPingColor.isVisible(), "ping colours follow Dynamic Ping Number");
        tab.dynamicPingNumber.setValue(true);
        expect(tab.lowPingColor.isVisible(), "ping colours shown with Dynamic Ping Number");
        expect(!tab.pingNumberColor.isVisible(), "dynamic ping hides the fixed picker");
        tab.numericPing.reset();
    }

    private static void pingColors(TabEditor tab) {
        expect(tab.pingColor(64) == 0xFF55FF55 && tab.pingColor(65) == 0xFFFFFF55 && tab.pingColor(120) == 0xFFFFFF55
                && tab.pingColor(121) == 0xFFFF5555 && tab.pingColor(250) == 0xFFFF5555
                && tab.pingColor(251) == 0xFFAA0000, "ping thresholds");
        tab.hidePingOver500.setValue(true);
        expect(tab.hidesPing(501) && !tab.hidesPing(500) && tab.hidesPing(-1), "ping above 500 hides");
        tab.hidePingOver500.setValue(false);
    }

    private static void names() {
        Text name = Text.literal("[VIP] ").formatted(Formatting.GOLD).append(Text.literal("Nick").formatted(Formatting.GRAY));
        Text colored = TabEditor.recolor(name, "nick", 0xFF0000);
        List<String> parts = new ArrayList<>();
        List<Style> styles = new ArrayList<>();
        colored.visit((style, part) -> {
            parts.add(part);
            styles.add(style);
            return Optional.empty();
        }, Style.EMPTY);
        expect(colored.getString().equals("[VIP] Nick"), "text unchanged");
        int prefix = parts.indexOf("[VIP] ");
        int nick = parts.indexOf("Nick");
        expect(prefix >= 0 && styles.get(prefix).getColor().getRgb() == 0xFFAA00, "prefix keeps the server colour");
        expect(nick >= 0 && styles.get(nick).getColor().getRgb() == 0xFF0000, "only the nickname is recoloured");
        expect(TabEditor.recolor(Text.literal("Hidden"), "nick", 0xFF0000).getStyle().getColor().getRgb() == 0xFF0000,
                "unknown layout colours the whole name");
        expect(TabEditor.containsWord("[A] Nick | 5", "nick") && !TabEditor.containsWord("[A] Nick_2", "nick")
                && !TabEditor.containsWord("Nickname", "nick"), "nickname matches whole words only");
    }

    private static void nametagPing() {
        var ping = PingHud.getInstance();
        expect(!ping.nametagPing.isValue() && !ping.pingAbove.isVisible(), "nametag ping starts hidden");
        ping.nametagPing.setValue(true);
        expect(ping.pingAbove.isVisible() && ping.pingAbove.isValue(), "above is the default placement");
        expect(ping.nametagLine(65, false).getString().equals("Ping: 65 ms"), "remote latency uses its own value");
        ping.updatePing(42, 1, System.nanoTime());
        ping.reverseOrder.setValue(true);
        expect(ping.nametagLine(65, true).getString().equals("42 ms Ping"), "own ping uses cached reading and reverse order");
        ping.resetPingCache();
        ping.reverseOrder.reset();
        ping.nametagPing.reset();
    }

    private static void totemLabels() {
        var hud = TotemCounterHud.getInstance();
        Text name = Text.literal("Nick").formatted(Formatting.GOLD);
        expect(hud.showForSelf.isValue() && hud.showTabList.isValue() && hud.showNametag.isValue(), "totem displays start enabled");
        expect(!hud.renderFirst.isVisible() && !hud.prefixColor.isVisible(), "dependent controls start hidden");
        expect(hud.resetKey.getKey() < 0 && hud.resetCounters.getRunnable() != null, "unbound reset and manual reset");
        expect(hud.inline(name, null) == name, "no decoration without pops");
        Text before = hud.inline(name, hud.format(3, true));
        expect(before.getString().equals("-3 | Nick") && before.getSiblings().getLast() == name, "counter preserves styled name");
        hud.flip.setValue(true);
        expect(hud.inline(name, hud.format(1, true)).getString().equals("Nick | -1"), "flip counter after name");
        hud.separateNametag.setValue(true);
        hud.showPrefix.setValue(true);
        expect(hud.renderFirst.isVisible() && hud.prefixColor.isVisible(), "separate counter and prefix controls");
        hud.showNametag.setValue(false);
        expect(!hud.renderFirst.isVisible() && !hud.prefixColor.isVisible(), "hidden nametags with icon mode");
        hud.iconMode.setValue(false);
        hud.background.setValue(true);
        expect(hud.format(1, true).getString().equals("-1 Totem") && hud.format(2, true).getString().equals("-2 Totems"), "totem label agreement");
        hud.flip.reset();
        hud.showNametag.reset();
        hud.showPrefix.reset();
        hud.separateNametag.reset();
        hud.iconMode.reset();
        hud.background.reset();
    }

    private static void expect(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }
}
