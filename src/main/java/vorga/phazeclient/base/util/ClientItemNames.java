package vorga.phazeclient.base.util;

import vorga.phazeclient.api.system.logging.FailureNotice;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.resource.language.TranslationStorage;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.resource.ResourceManager;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.text.TranslatableTextContent;
import net.minecraft.util.Language;
import net.minecraft.util.Rarity;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ClientItemNames {
    private static final Pattern ARGUMENT = Pattern.compile("%(?:(\\d+)\\$)?([A-Za-z%]|$)");
    private static volatile Dictionaries dictionaries;

    private ClientItemNames() { }

    public static synchronized void reload(ResourceManager manager) {
        dictionaries = new Dictionaries(
                TranslationStorage.load(manager, List.of("en_us"), false),
                TranslationStorage.load(manager, List.of("ru_ru"), false));
    }

    private static Dictionaries dictionaries() {
        Dictionaries current = dictionaries;
        if (current == null) {
            synchronized (ClientItemNames.class) {
                current = dictionaries;
                if (current == null) {
                    reload(MinecraftClient.getInstance().getResourceManager());
                    current = dictionaries;
                }
            }
        }
        return current;
    }

    public static Name capture(ItemStack stack) {
        return new Name(stack);
    }

    public static MutableText displayName(ItemStack stack) {
        return capture(stack).text();
    }

    public static final class Name {
        private final Item item;
        private final Text raw;
        private final Text formatted;
        private final boolean userNamed;
        private final Rarity rarity;

        private Name(ItemStack stack) {
            item = stack.getItem();
            raw = stack.getName().copy();
            formatted = stack.getFormattedName().copy();
            userNamed = isUserNamed(stack);
            rarity = stack.getRarity();
        }

        public boolean matches(ItemStack stack) {
            return item == stack.getItem() && rarity == stack.getRarity()
                    && userNamed == isUserNamed(stack) && raw.equals(stack.getName());
        }

        public boolean isOf(Item expected) {
            return item == expected;
        }

        public MutableText text() {
            if (userNamed) return formatted.copy();
            return localize(formatted, dictionaries(), Lang.RU.equals(Lang.getActive()));
        }
    }

    private static boolean isUserNamed(ItemStack stack) {
        return stack.getCustomName() != null || stack.hasChangedComponent(DataComponentTypes.ITEM_NAME);
    }

    private static MutableText localize(Text source, Dictionaries tables, boolean russian) {
        MutableText result;
        if (source.getContent() instanceof TranslatableTextContent translated) {
            String pattern = lookup(translated.getKey(), translated.getFallback(), tables, russian);
            result = format(pattern, translated.getArgs(), tables, russian);
        } else {
            result = source.copyContentOnly();
        }
        result.setStyle(source.getStyle());
        for (Text sibling : source.getSiblings()) {
            result.append(localize(sibling, tables, russian));
        }
        return result;
    }

    private static String lookup(String key, String fallback, Dictionaries tables, boolean russian) {
        Language selected = russian ? tables.russian : tables.english;
        if (selected.hasTranslation(key)) return selected.get(key);
        String armorFallback = Lang.t(key);
        if (!armorFallback.equals(key)) return armorFallback;
        if (tables.english.hasTranslation(key)) return tables.english.get(key);
        String builtIn = DefaultEnglish.VALUES.get(key);
        return builtIn != null ? builtIn : fallback != null ? fallback : key;
    }

    private static MutableText format(String pattern, Object[] args, Dictionaries tables, boolean russian) {
        MutableText result = Text.empty();
        Matcher matcher = ARGUMENT.matcher(pattern);
        int cursor = 0;
        int nextArgument = 0;
        while (matcher.find()) {
            if (matcher.start() > cursor) result.append(Text.literal(pattern.substring(cursor, matcher.start())));
            String type = matcher.group(2);
            if ("%".equals(type) && matcher.group(1) == null) {
                result.append(Text.literal("%"));
            } else if ("s".equals(type)) {
                int index;
                try {
                    index = matcher.group(1) == null ? nextArgument++ : Integer.parseInt(matcher.group(1)) - 1;
                } catch (NumberFormatException invalid) {
                    return Text.literal(pattern);
                }
                if (index < 0 || index >= args.length) return Text.literal(pattern);
                Object argument = args[index];
                result.append(argument instanceof Text text
                        ? localize(text, tables, russian) : Text.literal(String.valueOf(argument)));
            } else {
                return Text.literal(pattern);
            }
            cursor = matcher.end();
        }
        if (cursor < pattern.length()) result.append(Text.literal(pattern.substring(cursor)));
        return result;
    }

    private record Dictionaries(Language english, Language russian) { }

    private static final class DefaultEnglish {
        private static final Map<String, String> VALUES = load();

        private static Map<String, String> load() {
            Map<String, String> values = new HashMap<>();
            try (InputStream input = Language.class.getResourceAsStream("/assets/minecraft/lang/en_us.json")) {
                if (input != null) Language.load(input, values::put);
            } catch (IOException | com.google.gson.JsonParseException failure) {
                FailureNotice.ITEM_LANGUAGE.warnOnce(failure);
                return Map.of();
            }
            return Map.copyOf(values);
        }
    }
}
