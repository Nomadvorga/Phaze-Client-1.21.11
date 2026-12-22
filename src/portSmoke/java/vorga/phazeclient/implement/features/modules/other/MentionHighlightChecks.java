package vorga.phazeclient.implement.features.modules.other;

import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.text.TextVisitFactory;

public final class MentionHighlightChecks {
    private MentionHighlightChecks() { }

    public static void run(MinecraftClient mc) {
        var module = MentionHighlight.getInstance();
        String name = mc.player.getGameProfile().name();
        boolean enabled = module.isState(), sound = module.playSound.isValue(), exact = module.matchUsername.isValue();
        boolean bold = module.bold.isValue(), underline = module.underline.isValue(), color = module.recolor.isValue();
        String extras = module.extraTriggers.getText();
        try {
            module.setStateSilent(true);
            module.playSound.setValue(false);
            module.matchUsername.setValue(true);
            module.extraTriggers.setText("а,я,ё,x,слово,два слова");
            module.bold.setValue(true);
            module.underline.setValue(true);
            module.recolor.setValue(true);
            if (!module.highlightColor.isNoAlpha()) throw new AssertionError("Alpha slider");
            for (String suffix : new String[]{"YT", "ц1ав", "_", "9"}) {
                check(module, Text.literal(name + suffix + " " + suffix + name), "");
            }
            check(module, Text.literal("<" + name + "_YT> " + name), name);
            check(module, Text.literal("<" + name + "> слово"), "");
            check(module, Text.literal("@" + name + ", привет"), name);
            check(module, Text.literal("моя азбука ёлка xy словом предслово слово_ слово2"), "");
            check(module, Text.literal("😀 Я, Ё! §oСло§aВо§r. два слова"), "ЯЁСлоВодва слова");
            var style = Style.EMPTY.withColor(0x112233).withItalic(true).withBold(false).withUnderline(false);
            var message = Text.literal("а").append("рка ").append(Text.literal("Сло").setStyle(style))
                    .append(Text.literal("во").setStyle(style.withColor(0x556677))).append("!");
            check(module, message, "Слово");
            module.matchUsername.setValue(false);
            check(module, Text.literal(name + "YT " + name + "ц1ав маяк"), name + name);
            System.out.println("Mention Highlight checks passed for " + name);
        } finally {
            module.extraTriggers.setText(extras);
            module.matchUsername.setValue(exact);
            module.playSound.setValue(sound);
            module.bold.setValue(bold);
            module.underline.setValue(underline);
            module.recolor.setValue(color);
            module.setStateSilent(enabled);
        }
    }

    private static void check(MentionHighlight module, Text message, String expected) {
        Text result = module.processIncoming(message);
        if (!TextVisitFactory.removeFormattingCodes(message).equals(TextVisitFactory.removeFormattingCodes(result))) {
            throw new AssertionError("Text changed");
        }
        StringBuilder actual = new StringBuilder();
        TextVisitFactory.visitFormatted(result, Style.EMPTY, (index, style, cp) -> {
            if (style.isBold() || style.isUnderlined()) {
                if (!style.isBold() || !style.isUnderlined() || style.getColor() == null
                        || style.getColor().getRgb() != (module.highlightColor.getColor() & 0xFFFFFF)
                        || (expected.equals("Слово") && !style.isItalic())) throw new AssertionError(style);
                actual.appendCodePoint(cp);
            }
            return true;
        });
        if (!expected.contentEquals(actual)) throw new AssertionError(message + " expected " + expected + " got " + actual);
    }
}
