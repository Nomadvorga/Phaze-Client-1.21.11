package vorga.phazeclient.base.util;

import net.minecraft.Bootstrap;
import net.minecraft.SharedConstants;
import net.minecraft.client.resource.language.TranslationStorage;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.ProfileComponent;
import com.mojang.authlib.GameProfile;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.resource.Resource;
import net.minecraft.resource.ResourceManager;
import net.minecraft.resource.ResourcePack;
import net.minecraft.text.MutableText;
import net.minecraft.text.StringVisitable;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Language;
import net.minecraft.util.Rarity;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Stream;

/** CPU-only runtime message checks; no Minecraft client, window or GL context is launched. */
public final class RuntimeLocalizationChecks {
    private static int checks;
    private static final String ENGLISH = """
            {"item.minecraft.golden_helmet":"Golden Helmet",
             "item.minecraft.diamond_pickaxe":"Diamond Pickaxe",
             "item.minecraft.diamond":"Diamond", "block.minecraft.oak_log":"Oak Log",
             "block.minecraft.player_head.named":"%s's Head"}
            """;
    private static final String RUSSIAN = """
            {"item.minecraft.golden_helmet":"Золотой шлем",
             "item.minecraft.diamond_pickaxe":"Алмазная кирка",
             "item.minecraft.diamond":"Алмаз", "block.minecraft.oak_log":"Дубовое бревно",
             "block.minecraft.player_head.named":"Голова %s"}
            """;

    public static void main(String[] args) throws Exception {
        SharedConstants.createGameVersion();
        Bootstrap.initialize();
        String previousClientLocale = Lang.getActive();
        Language previousMinecraftLocale = Language.getInstance();
        try {
            MemoryResources resources = new MemoryResources(ENGLISH, RUSSIAN);
            ClientItemNames.reload(resources);
            checkMatrix(resources);
            checkLocaleSwitchAndReload(resources);
            checkOfflineFallback();
            checkAlertTranslations();
            String vanillaPath = args.length > 0 ? args[0] : System.getProperty("phaze.localization.ruAsset");
            if (vanillaPath != null) checkVanillaAssets(Path.of(vanillaPath));
        } finally {
            Lang.setActive(previousClientLocale);
            Language.setInstance(previousMinecraftLocale);
        }
        System.out.println("Runtime localization checks passed: " + checks);
    }

    private static void checkMatrix(MemoryResources resources) {
        List<StyledCharacter> prefix = null;
        for (String minecraftLocale : List.of("en_us", "ru_ru")) {
            Language minecraftLanguage = TranslationStorage.load(resources, List.of(minecraftLocale), false);
            Language.setInstance(minecraftLanguage);
            for (String clientLocale : List.of(Lang.EN, Lang.RU)) {
                Lang.setActive(clientLocale);
                boolean russian = Lang.RU.equals(clientLocale);
                ItemStack helmet = new ItemStack(Items.GOLDEN_HELMET);
                check(helmet.getName().getString().equals(minecraftLocale.equals("ru_ru") ? "Золотой шлем" : "Golden Helmet"),
                        "Minecraft itself still uses its own locale");
                Text low = RuntimeMessages.armor(ClientItemNames.capture(helmet), EquipmentSlot.HEAD, false);
                check(low.getString().equals(russian ? "Золотой шлем почти сломался!" : "Golden Helmet is about to break!"),
                        "armor body and standard name follow client " + clientLocale + " with Minecraft " + minecraftLocale);
                Text broken = RuntimeMessages.armor(ClientItemNames.capture(helmet), EquipmentSlot.HEAD, true);
                check(broken.getString().equals(russian ? "Золотой шлем сломался!" : "Golden Helmet broke!"),
                        "break message follows client locale");
                Text branded = PhazeAnnouncements.systemMessage(low);
                check(branded.getString().equals("Phaze Client · " + low.getString()), "exact brand spelling and separator retained");
                List<StyledCharacter> nextPrefix = characters(branded).subList(0, "Phaze Client · ".length());
                if (prefix == null) prefix = List.copyOf(nextPrefix);
                else check(prefix.equals(nextPrefix), "brand gradient, bold and separator style do not change with either locale");

                ItemStack rareHelmet = helmet.copy();
                rareHelmet.set(DataComponentTypes.RARITY, Rarity.EPIC);
                assertStyledName(RuntimeMessages.armor(ClientItemNames.capture(rareHelmet), EquipmentSlot.HEAD, false),
                        ClientItemNames.displayName(rareHelmet), "standard name retains rarity color");

                ItemStack pickaxe = new ItemStack(Items.DIAMOND_PICKAXE);
                Text lowPickaxe = RuntimeMessages.pickaxeLow(pickaxe, 17);
                check(lowPickaxe.getString().equals(russian
                                ? "Алмазная кирка — низкая прочность (осталось использований: 17)"
                                : "Diamond Pickaxe durability is low (17 uses left)"),
                        "pickaxe alert includes client-localized actual item name and remaining uses");
                for (Item item : List.of(Items.DIAMOND, Items.OAK_LOG)) {
                    ItemStack stack = new ItemStack(item);
                    String expectedName = item == Items.DIAMOND ? (russian ? "Алмаз" : "Diamond")
                            : russian ? "Дубовое бревно" : "Oak Log";
                    check(RuntimeMessages.pickup(ClientItemNames.capture(stack), 3).getString().equals(
                                    (russian ? "Подобрано · " : "Pickup · ") + expectedName + " x3"),
                            "general standard item/block names follow client locale in real pickup messages");
                }
                ItemStack playerHead = new ItemStack(Items.PLAYER_HEAD);
                playerHead.set(DataComponentTypes.PROFILE, ProfileComponent.ofStatic(new GameProfile(
                        UUID.fromString("12345678-1234-5678-1234-567812345678"), "Golden_Helmet")));
                String headName = ClientItemNames.displayName(playerHead).getString();
                check(headName.contains("Golden_Helmet") && !headName.contains("%s")
                                && headName.contains(russian ? "Голова" : "Head"),
                        "standard player-head name translates its template while preserving the actual player name");

                MutableText customName = Text.literal("custom").setStyle(Style.EMPTY.withColor(0x17A8CA)
                                .withBold(true).withItalic(false))
                        .append(Text.literal(" title").setStyle(Style.EMPTY.withColor(0xF27831)
                                .withUnderline(true).withItalic(true)));
                ItemStack customHelmet = helmet.copy();
                customHelmet.set(DataComponentTypes.CUSTOM_NAME, customName);
                checkCustomName(customHelmet);
                ItemStack customPickaxe = pickaxe.copy();
                customPickaxe.set(DataComponentTypes.CUSTOM_NAME, customName.copy());
                assertStyledName(RuntimeMessages.pickaxeLow(customPickaxe, 7), customPickaxe.getFormattedName(),
                        "pickaxe warning preserves every custom-name styled span");
                ItemStack override = helmet.copy();
                override.set(DataComponentTypes.ITEM_NAME, customName.copy());
                checkCustomName(override);
                override.set(DataComponentTypes.ITEM_NAME, Text.translatable("item.minecraft.golden_helmet")
                        .setStyle(Style.EMPTY.withColor(0xAA33CC)));
                checkCustomName(override);
                check(Language.getInstance() == minecraftLanguage, "message building never changes Minecraft's language singleton");
            }
        }
        Lang.setActive(Lang.RU);
        check(RuntimeMessages.armor(ClientItemNames.capture(new ItemStack(Items.LEATHER_CHESTPLATE)), EquipmentSlot.CHEST, false)
                .getString().equals("Кожаная куртка почти сломалась!"), "Russian feminine armor agreement");
        check(RuntimeMessages.armor(ClientItemNames.capture(new ItemStack(Items.CHAINMAIL_CHESTPLATE)), EquipmentSlot.CHEST, true)
                .getString().equals("Кольчуга сломалась!"), "Russian chainmail feminine agreement");
        check(RuntimeMessages.armor(ClientItemNames.capture(new ItemStack(Items.GOLDEN_BOOTS)), EquipmentSlot.FEET, false)
                .getString().equals("Золотые ботинки почти сломались!"), "Russian plural armor agreement");
    }

    private static void checkCustomName(ItemStack stack) {
        Text expected = stack.getFormattedName();
        ClientItemNames.Name captured = ClientItemNames.capture(stack);
        check(captured.text().equals(expected), "custom name content tree and styles remain untouched");
        check(captured.matches(stack), "unchanged name snapshot is reused by armor ticks");
        assertStyledName(RuntimeMessages.armor(captured, EquipmentSlot.HEAD, false), expected,
                "armor warning preserves every custom-name styled span");
        assertStyledName(RuntimeMessages.armor(captured, EquipmentSlot.HEAD, true), expected,
                "break warning preserves every custom-name styled span");
        assertStyledName(RuntimeMessages.pickup(captured, 2), expected,
                "pickup message preserves every custom-name styled span");
        ItemStack renamed = stack.copy();
        renamed.set(DataComponentTypes.CUSTOM_NAME, Text.literal("a different name"));
        check(!captured.matches(renamed), "changed custom name invalidates the armor snapshot");
    }

    private static void checkLocaleSwitchAndReload(MemoryResources resources) {
        ClientItemNames.Name captured = ClientItemNames.capture(new ItemStack(Items.GOLDEN_HELMET));
        Lang.setActive(Lang.RU);
        check(captured.text().getString().equals("Золотой шлем"), "captured name resolves Russian");
        Lang.setActive(Lang.EN);
        check(captured.text().getString().equals("Golden Helmet"), "existing snapshot immediately follows client locale switch");
        Lang.setActive(Lang.RU);
        int readsBefore = resources.reads;
        for (int i = 0; i < 1000; i++) captured.text();
        check(resources.reads == readsBefore, "repeated name lookups never reread or parse resource JSON");
        resources.set("ru_ru", RUSSIAN.replace("Золотой шлем", "Шлем из набора"));
        ClientItemNames.reload(resources);
        check(captured.text().getString().equals("Шлем из набора"), "resource reload refreshes the same name snapshot");
        Lang.setActive(Lang.EN);
        check(captured.text().getString().equals("Golden Helmet"), "Russian pack reload does not contaminate English names");
        resources.set("en_us", ENGLISH.replace("Golden Helmet", "Pack Helmet"));
        ClientItemNames.reload(resources);
        check(captured.text().getString().equals("Pack Helmet"), "English resource overrides refresh too");
    }

    private static void checkOfflineFallback() {
        ClientItemNames.reload(new MemoryResources("{}", "{}"));
        for (String locale : List.of(Lang.EN, Lang.RU)) {
            Lang.setActive(locale);
            for (Item item : List.of(Items.LEATHER_HELMET, Items.LEATHER_CHESTPLATE, Items.LEATHER_LEGGINGS,
                    Items.LEATHER_BOOTS, Items.CHAINMAIL_HELMET, Items.CHAINMAIL_CHESTPLATE, Items.CHAINMAIL_LEGGINGS,
                    Items.CHAINMAIL_BOOTS, Items.COPPER_HELMET, Items.COPPER_CHESTPLATE, Items.COPPER_LEGGINGS,
                    Items.COPPER_BOOTS, Items.IRON_HELMET, Items.IRON_CHESTPLATE, Items.IRON_LEGGINGS, Items.IRON_BOOTS,
                    Items.GOLDEN_HELMET, Items.GOLDEN_CHESTPLATE, Items.GOLDEN_LEGGINGS, Items.GOLDEN_BOOTS,
                    Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS,
                    Items.NETHERITE_HELMET, Items.NETHERITE_CHESTPLATE, Items.NETHERITE_LEGGINGS, Items.NETHERITE_BOOTS,
                    Items.TURTLE_HELMET, Items.ELYTRA)) {
                String name = ClientItemNames.displayName(new ItemStack(item)).getString();
                check(!name.startsWith("item.") && !name.isBlank(), "every armor piece has an offline name");
                check(name.codePoints().anyMatch(c -> c >= 'А' && c <= 'я') == Lang.RU.equals(locale),
                        "offline armor fallback follows client locale");
            }
        }
    }

    private static void checkAlertTranslations() {
        for (String key : List.of("alert.required_hotbar_item", "alert.auction.empty_hand", "alert.binds.failed",
                "alert.totem.lost", "alert.shifttap.blocked", "alert.shifttap.no_world", "alert.shifttap.disabled",
                "alert.shifttap.server_rules", "alert.shifttap.whitelist", "alert.translator.original", "alert.unknown_player")) {
            Lang.setActive(Lang.EN);
            String english = Lang.t(key);
            Lang.setActive(Lang.RU);
            check(!Lang.t(key).equals(key) && !Lang.t(key).equals(english), "stock alert has distinct EN/RU text: " + key);
        }
        check(Lang.translate("Comfortable Text Selection").equals("Comfortable Text Selection"), "removed selection option has no stale translation");
        check(Lang.translate("Dynamic Cursor").equals("Dynamic Cursor"), "removed cursor option has no stale translation");
    }

    private static void checkVanillaAssets(Path russianFile) throws Exception {
        String english;
        try (InputStream input = Language.class.getResourceAsStream("/assets/minecraft/lang/en_us.json")) {
            if (input == null) throw new AssertionError("Named Minecraft JAR is missing its English language asset");
            english = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        MemoryResources vanilla = new MemoryResources(english, Files.readString(russianFile, StandardCharsets.UTF_8));
        ClientItemNames.reload(vanilla);
        checkMatrix(vanilla);
    }

    private static void assertStyledName(Text message, Text expected, String description) {
        String name = expected.getString();
        int offset = message.getString().indexOf(name);
        check(offset >= 0, description + " (name text)");
        check(characters(message).subList(offset, offset + name.length()).equals(characters(expected)), description + " (styles)");
    }

    private static List<StyledCharacter> characters(Text text) {
        List<StyledCharacter> result = new ArrayList<>();
        text.visit((StringVisitable.StyledVisitor<Void>) (style, value) -> {
            for (int i = 0; i < value.length(); i++) result.add(new StyledCharacter(value.charAt(i), style));
            return Optional.empty();
        }, Style.EMPTY);
        return result;
    }

    private record StyledCharacter(char value, Style style) { }

    private static final class MemoryResources implements ResourceManager {
        private final Map<Identifier, byte[]> files = new HashMap<>();
        private int reads;

        private MemoryResources(String english, String russian) {
            set("en_us", english);
            set("ru_ru", russian);
        }

        private void set(String locale, String json) {
            files.put(Identifier.ofVanilla("lang/" + locale + ".json"), json.getBytes(StandardCharsets.UTF_8));
        }

        @Override public Set<String> getAllNamespaces() { return Set.of("minecraft"); }
        @Override public Optional<Resource> getResource(Identifier id) {
            byte[] bytes = files.get(id);
            if (bytes == null) return Optional.empty();
            return Optional.of(new Resource(null, () -> {
                reads++;
                return new ByteArrayInputStream(bytes);
            }));
        }
        @Override public List<Resource> getAllResources(Identifier id) { return getResource(id).stream().toList(); }
        @Override public Map<Identifier, Resource> findResources(String path, Predicate<Identifier> filter) { return Map.of(); }
        @Override public Map<Identifier, List<Resource>> findAllResources(String path, Predicate<Identifier> filter) { return Map.of(); }
        @Override public Stream<ResourcePack> streamResourcePacks() { return Stream.empty(); }
    }

    private static void check(boolean condition, String description) {
        checks++;
        if (!condition) throw new AssertionError(description);
    }
}
