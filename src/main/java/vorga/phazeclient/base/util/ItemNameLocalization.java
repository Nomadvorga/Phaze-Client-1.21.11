package vorga.phazeclient.base.util;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.resource.language.TranslationStorage;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.item.ItemStack;
import net.minecraft.resource.ResourceManager;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.text.TranslatableTextContent;
import net.minecraft.util.Language;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ItemNameLocalization {
    private static final Pattern ARG_FORMAT = Pattern.compile("%(?:(\\d+)\\$)?([A-Za-z%]|$)");
    private static volatile LocaleCache english;
    private static volatile LocaleCache russian;

    private ItemNameLocalization() {
    }

    static Text getName(ItemStack stack, boolean useRussian) {
        if (stack == null) return Text.empty();

        Text name = stack.getFormattedName();
        if (stack.getCustomName() != null || stack.hasChangedComponent(DataComponentTypes.ITEM_NAME)) {
            return name;
        }

        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.getResourceManager() == null) return name;
        return localize(name, translations(client.getResourceManager(), useRussian));
    }

    private static Language translations(ResourceManager resources, boolean useRussian) {
        Language generation = Language.getInstance();
        LocaleCache cached = useRussian ? russian : english;
        if (cached != null && cached.matches(resources, generation)) return cached.translations();

        synchronized (ItemNameLocalization.class) {
            cached = useRussian ? russian : english;
            if (cached == null || !cached.matches(resources, generation)) {
                TranslationStorage storage = TranslationStorage.load(resources,
                        useRussian ? List.of("en_us", "ru_ru") : List.of("en_us"), false);
                cached = new LocaleCache(resources, generation, storage);
                if (useRussian) russian = cached;
                else english = cached;
            }
        }
        return cached.translations();
    }

    private static MutableText localize(Text source, Language translations) {
        MutableText result;
        if (source.getContent() instanceof TranslatableTextContent content
                && translations.hasTranslation(content.getKey())) {
            result = expand(content, translations);
        } else {
            result = source.copyContentOnly();
        }
        result.setStyle(source.getStyle());
        for (Text sibling : source.getSiblings()) {
            result.append(localize(sibling, translations));
        }
        return result;
    }

    private static MutableText expand(TranslatableTextContent content, Language translations) {
        String template = translations.get(content.getKey());
        MutableText result = Text.empty();
        Matcher matcher = ARG_FORMAT.matcher(template);
        Object[] arguments = content.getArgs();
        int nextArgument = 0;
        int end = 0;

        try {
            while (matcher.find(end)) {
                appendLiteral(result, template.substring(end, matcher.start()));
                String type = matcher.group(2);
                if ("%".equals(type) && "%%".equals(matcher.group())) {
                    result.append("%");
                } else {
                    if (!"s".equals(type)) throw new IllegalArgumentException("Unsupported translation format");
                    String explicitIndex = matcher.group(1);
                    int index = explicitIndex == null ? nextArgument++ : Integer.parseInt(explicitIndex) - 1;
                    if (index < 0 || index >= arguments.length) {
                        throw new IllegalArgumentException("Missing translation argument");
                    }
                    Object argument = arguments[index];
                    result.append(argument instanceof Text text
                            ? localize(text, translations)
                            : Text.literal(String.valueOf(argument)));
                }
                end = matcher.end();
            }
            appendLiteral(result, template.substring(end));
            return result;
        } catch (IllegalArgumentException ignored) {
            return Text.literal(template);
        }
    }

    private static void appendLiteral(MutableText result, String part) {
        if (part.indexOf('%') >= 0) throw new IllegalArgumentException("Invalid translation format");
        result.append(part);
    }

    private record LocaleCache(ResourceManager resources, Language generation, TranslationStorage translations) {
        private boolean matches(ResourceManager resources, Language generation) {
            return this.resources == resources && this.generation == generation;
        }
    }
}
