package vorga.phazeclient.implement.features.modules.other;

import net.minecraft.client.gui.hud.ChatHudLine;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.List;

public final class TranslatorChecks {
    public static void main(String[] args) {
        Text text = Text.literal("same");
        var first = new ChatHudLine(7, text, null, null);
        var second = new ChatHudLine(7, text, null, null);
        var history = new ArrayList<>(List.of(second, first));
        check(first.equals(second) && Translator.indexOfLine(history, first) == 1);
        history.remove(1);
        check(Translator.indexOfLine(history, first) == -1);
        var newer = row(true);
        var older = row(true);
        var rows = new ArrayList<>(List.of(newer, row(true), row(false), row(false), older));
        ChatHelper.removeWrappedLines(rows, 1);
        check(rows.size() == 2 && rows.getFirst() == newer && rows.getLast() == older);
        ChatHelper.removeWrappedLines(rows, 2);
        check(rows.size() == 2);
        ChatHelper.removeWrappedLines(rows, 1);
        check(rows.size() == 1 && rows.getFirst() == newer);
        var translator = Translator.getInstance();
        translator.translationOptions.selected("Auto-Detect Source");
        var original = translator.keyFor("gg");
        check(translator.isCurrent(0, original, ""));
        translator.translationOptions.selected("Auto-Detect Source", "Expand Slang");
        check(!translator.isCurrent(0, original, ""));
        translator.translationOptions.selected();
        translator.sourceLanguage.selected("English");
        var manual = translator.keyFor("gg");
        check(!manual.equals(original));
        translator.provider.selected("Apify");
        check(!translator.isCurrent(0, manual, ""));
        var apify = translator.keyFor("gg");
        translator.apifyActor.setText("test~mock");
        check(!translator.isCurrent(0, apify, ""));
        var next = translator.keyFor("gg");
        check(translator.isCurrent(0, next, ""));
        check(!translator.isCurrent(0, next, "changed"));
        translator.deactivate();
        check(!translator.isCurrent(0, next, ""));
        System.out.println("Translator checks passed");
    }

    private static ChatHudLine.Visible row(boolean end) {
        return new ChatHudLine.Visible(7, OrderedText.EMPTY, null, end);
    }

    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
}
