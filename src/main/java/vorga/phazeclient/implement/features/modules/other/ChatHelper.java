package vorga.phazeclient.implement.features.modules.other;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Style;
import net.minecraft.text.OrderedText;
import net.minecraft.util.Util;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Optional;
import vorga.phazeclient.base.util.PhazeBadgeUtil;
import vorga.phazeclient.api.feature.module.setting.implement.ColorSetting;
import vorga.phazeclient.api.feature.module.setting.implement.BindSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SelectSetting;
import vorga.phazeclient.api.feature.module.setting.implement.TextSetting;
import net.minecraft.client.gui.hud.ChatHud;
import net.minecraft.client.gui.hud.ChatHudLine;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ValueSetting;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.implement.config.ConfigEffects;
import vorga.phazeclient.mixins.ChatHudAccessor;
import vorga.phazeclient.mixins.NativeImageGetColorInvoker;

import io.github.imurx.arboard.ImageData;
import io.github.imurx.arboard.Clipboard;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ChatHelper extends Module {
    private static final ChatHelper INSTANCE = new ChatHelper();
    private final Runnable trimHistory = this::trimHistory;

    public final SectionSetting generalSection = new SectionSetting("General");
    public final BooleanSetting collapseRepeats = new BooleanSetting(
            "Collapse Repeats",
            "Group matching chat messages and display their count"
    ).setValue(true);
    public final SectionSetting screencopySection = new SectionSetting("Screencopy");
    public final BooleanSetting screencopy = new BooleanSetting(
            "Screencopy",
            "Copy taken screenshots to the system clipboard (F2)"
    ).setValue(true);

    public final SectionSetting historySection = new SectionSetting("Longer Chat History");
    public final BooleanSetting longerHistory = new BooleanSetting(
            "Longer Chat History",
            "Raise the chat scrollback / sent-message history cap above the vanilla 100-line limit"
    ).setValue(false).onChange(v -> getInstance().phaze$applyHistoryLimit());
    public final BooleanSetting unlimited = new BooleanSetting("Unlimited Chat", "Keep all messages in memory until history is cleared")
            .setValue(false).visible(longerHistory::isValue).onChange(v -> phaze$applyHistoryLimit());
    public final ValueSetting historyLimit = new ValueSetting(
            "History Limit",
            "Maximum number of chat lines and recent messages kept in memory when Longer Chat History is on"
    ).range(200, 32767).setValue(1000)
            .visible(() -> longerHistory.isValue() && !unlimited.isValue()).onChange(v -> phaze$applyHistoryLimit());

    public final SectionSetting antiCapsSection = new SectionSetting("Anti Caps");
    public final BooleanSetting antiCaps = new BooleanSetting(
            "Anti Caps",
            "Auto-lowercase outgoing chat messages whose content is at least 75% uppercase"
    ).setValue(false);

    private static final float ANTI_CAPS_THRESHOLD = 0.75F;


    public final BooleanSetting disableChat = new BooleanSetting("Disable Chat", "Discard incoming chat messages").setValue(false);
    public final BooleanSetting keepOpen = new BooleanSetting("Keep Chat Open", "Keep typing after sending a message with Enter").setValue(false);
    public final BooleanSetting longLocal = new BooleanSetting("Long Singleplayer Chat", "Allow up to 10,000 characters in private singleplayer worlds").setValue(false);
    public final BooleanSetting tallChat = new BooleanSetting("Tall Chat", "Use the available screen height while typing").setValue(false);
    public final BindSetting visibilityKey = new BindSetting("Chat Visibility", "Hide or restore chat without losing messages").setKey(-1);
    public final ValueSetting chatOpacity = new ValueSetting("Chat Background Opacity", "Multiplier for the Minecraft chat background").range(0f, 1f).step(.05f).setValue(1);
    public final ValueSetting inputOpacity = new ValueSetting("Input Field Opacity", "Five keeps Minecraft's default opacity").range(0f, 10f).step(.1f).setValue(5);
    public final BooleanSetting chatShadow = new BooleanSetting("Chat Shadow", "Draw a shadow under chat messages").setValue(true);
    public final ColorSetting textColor = new ColorSetting("Text Color", "Default color for unformatted chat text").value(0xFFFFFFFF).noAlpha();
    public final BooleanSetting smooth = new BooleanSetting("Smooth Chat", "Animate incoming messages").setValue(true);
    public final ValueSetting smoothSpeed = new ValueSetting("Smooth Chat Speed", "Higher values animate faster").range(1f, 10f).step(.01f).setValue(3).visible(smooth::isValue);
    public final BooleanSetting timed = new BooleanSetting("Time-Based Stacking", "Also group matching messages separated by other lines").setValue(true).visible(collapseRepeats::isValue);
    public final ValueSetting stackSeconds = new ValueSetting("Stack Window", "Seconds to wait for another matching line").range(1, 60).setValue(10).visible(() -> collapseRepeats.isValue() && timed.isValue());
    public final BooleanSetting ignoreBlank = new BooleanSetting("Ignore Blank Lines", "Leave empty lines ungrouped").setValue(false).visible(collapseRepeats::isValue);
    public final BooleanSetting ignoreBreak = new BooleanSetting("Ignore Separators", "Leave divider lines ungrouped").setValue(false).visible(collapseRepeats::isValue);

    public final BooleanSetting tintName = new BooleanSetting("Recolor Name", "Use a custom color for your username").setValue(false);
    public final ColorSetting nameColor = new ColorSetting("Name Color", "Your username in chat").value(0xFFFFFFFF).noAlpha().visible(tintName::isValue);
    public final BooleanSetting nameBold = new BooleanSetting("Bold Name", "Emphasize your name").setValue(false);
    public final BooleanSetting nameItalic = new BooleanSetting("Italic Name", "Italicize your name").setValue(false);
    public final BooleanSetting nameUnderline = new BooleanSetting("Underline Name", "Underline your name").setValue(false);
    public final BooleanSetting nameStrike = new BooleanSetting("Strike Name", "Strike through your name").setValue(false);
    public final BooleanSetting nameObfuscate = new BooleanSetting("Obfuscate Name", "Display your name as scrambled glyphs").setValue(false);
    public final BooleanSetting ping = new BooleanSetting("Chat Ping Sound", "Play a chime on mention when Mention Highlight sound is off").setValue(true);
    public final BooleanSetting exact = new BooleanSetting("Exact Match", "Only ping for your full username").setValue(false).visible(ping::isValue);

    public final BooleanSetting timestamps = new BooleanSetting("Chat Timestamps", "Prefix messages with the local time").setValue(false);
    public final BooleanSetting brackets = new BooleanSetting("Show Brackets", "Surround timestamps with square brackets").setValue(true).visible(timestamps::isValue);
    public final ColorSetting timeColor = new ColorSetting("Timestamp Color", "Clock digits").value(0xFFAAAAAA).noAlpha().visible(timestamps::isValue);
    public final ColorSetting bracketColor = new ColorSetting("Brackets Color", "Clock brackets").value(0xFFAAAAAA).noAlpha().visible(() -> timestamps.isValue() && brackets.isValue());
    public final BooleanSetting twelve = new BooleanSetting("12-Hour Clock", "Switch between 12-hour and 24-hour time").setValue(true).visible(timestamps::isValue);
    public final BooleanSetting amPm = new BooleanSetting("Show AM/PM", "Include the time of day").setValue(false).visible(timestamps::isValue);
    public final BooleanSetting seconds = new BooleanSetting("Show Seconds", "Include seconds").setValue(false).visible(timestamps::isValue);
    public final BooleanSetting timeItalic = new BooleanSetting("Timestamp Italics", "Italicize the clock").setValue(true).visible(timestamps::isValue);
    public final BooleanSetting timeBold = new BooleanSetting("Timestamp Bold", "Use bold clock text").setValue(false).visible(timestamps::isValue);
    public final BooleanSetting copyChat = new BooleanSetting("Copy Chat", "Copy the entire hovered message to your clipboard").setValue(false);
    public final BooleanSetting rightClick = new BooleanSetting("Right Click to Copy", "Use the right mouse button in chat").setValue(true).visible(copyChat::isValue);
    public final BindSetting copyKey = new BindSetting("Copy Message Key", "Press while pointing at a message").setKey(org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT_CONTROL).visible(copyChat::isValue);
    public final BindSetting debugCopyKey = new BindSetting("Copy Message JSON", "Copy the hovered message with styles and links").setKey(-1).visible(copyChat::isValue);
    public final SelectSetting profanity = new SelectSetting("Profanity Filter", "Mask matching words in incoming and outgoing chat").value("Off", "Custom", "Normal", "High").selected("Off");
    public final TextSetting blockedWords = new TextSetting("Custom Words", "Comma-separated words or phrases").setText("").setMax(1024).visible(() -> !profanity.isSelected("Off"));
    public final BooleanSetting blockMessage = new BooleanSetting("Block Filtered Messages", "Block matching messages instead of masking words").setValue(false).visible(() -> !profanity.isSelected("Off"));
    private record Stack(Text displayed, long millis, int count) {}
    private final LinkedHashMap<String, Stack> recent = new LinkedHashMap<>();
    private boolean hidden;
    private long lastPing;
    private String filterKey;
    private Pattern filter;


    private final AtomicLong lastClipboardWriteMs = new AtomicLong(0L);
    private final AtomicLong lastClipboardErrorMs = new AtomicLong(0L);
    private static volatile Clipboard phaze$nativeClipboard;
    private static volatile boolean phaze$nativeClipboardBroken = false;

    private ChatHelper() {
        super("chat_helper", "Chat Helper", ModuleCategory.OTHER);
        setup(generalSection, disableChat, visibilityKey, keepOpen, longLocal, tallChat,
                new SectionSetting("Style"), chatShadow, textColor, chatOpacity, inputOpacity, smooth, smoothSpeed,
                new SectionSetting("Message Stacking"), collapseRepeats, timed, stackSeconds, ignoreBlank, ignoreBreak,
                new SectionSetting("Mentions"), ping, exact,
                new SectionSetting("Your Name"), tintName, nameColor, nameBold, nameItalic, nameUnderline, nameStrike, nameObfuscate,
                new SectionSetting("Timestamps"), timestamps, timeColor, brackets, bracketColor, twelve, amPm, seconds, timeItalic, timeBold,
                new SectionSetting("Copy Chat"), copyChat, rightClick, copyKey, debugCopyKey,
                new SectionSetting("Word Filter"), profanity, blockedWords, blockMessage,
                screencopySection, screencopy, historySection, longerHistory, unlimited, historyLimit, antiCapsSection, antiCaps);
        pair(disableChat, visibilityKey);
        pair(keepOpen, longLocal);
        pair(chatShadow, textColor);
        pair(chatOpacity, inputOpacity);
        pair(smooth, smoothSpeed);
        pair(collapseRepeats, timed);
        pair(ignoreBlank, ignoreBreak);
        pair(ping, exact);
        pair(tintName, nameColor);
        pair(nameBold, nameItalic);
        pair(nameUnderline, nameStrike);
        pair(timestamps, timeColor);
        pair(brackets, bracketColor);
        pair(twelve, amPm);
        pair(timeItalic, timeBold);
        pair(copyChat, rightClick);
        pair(copyKey, debugCopyKey);
        pair(longerHistory, unlimited);
    }

    public static ChatHelper getInstance() {
        return INSTANCE;
    }

    @Override
    public void activate() {
        super.activate();

        phaze$applyHistoryLimit();
    }

    @Override
    public void deactivate() {
        super.deactivate();
        clearStacks();
        hidden = false;

        phaze$applyHistoryLimit();
    }

    private void phaze$applyHistoryLimit() {
        ConfigEffects.afterApply(trimHistory);
    }

    private void trimHistory() {
        net.minecraft.client.MinecraftClient client = net.minecraft.client.MinecraftClient.getInstance();
        if (client == null || client.inGameHud == null) {
            return;
        }
        ChatHud hud = client.inGameHud.getChatHud();
        if (hud == null) {
            return;
        }
        int cap = getChatHistoryLimit();
        ChatHudAccessor accessor = (ChatHudAccessor) hud;
        List<ChatHudLine> messages = accessor.phaze$getMessages();
        if (messages != null) {
            while (messages.size() > cap) {
                messages.remove(messages.size() - 1);
            }
        }
        List<ChatHudLine.Visible> visibleMessages = accessor.phaze$getVisibleMessages();
        if (visibleMessages != null) {
            while (visibleMessages.size() > cap) {
                visibleMessages.remove(visibleMessages.size() - 1);
            }
        }
        net.minecraft.util.collection.ArrayListDeque<String> messageHistory = accessor.phaze$getMessageHistory();
        if (messageHistory != null) {
            while (messageHistory.size() > cap) {
                messageHistory.removeFirst();
            }
        }
    }

    @Override
    public String getDescription() {
        return "Style chat, group repeated messages, copy text and screenshots, and highlight your name";
    }

    @Override
    public String getIcon() {
        return "chat_helper.png";
    }

    @Override
    public float getIconSize() {
        return 28.35F;
    }

    @Override
    public float getIconOffsetY() {
        return -2.0F;
    }

    public OrderedText styleLine(OrderedText original) {
        if (!isEnabled()) return original;
        int color = textColor.getColor() & 0xFFFFFF;
        boolean shadow = chatShadow.isValue();
        if (shadow && color == 0xFFFFFF) return original;
        return visitor -> original.accept(new net.minecraft.text.CharacterVisitor() {
            private Style previous;
            private Style adjusted;
            @Override public boolean accept(int index, Style style, int codePoint) {
                if (style != previous) {
                    previous = style;
                    adjusted = style.getColor() == null ? style.withColor(color) : style;
                    if (!shadow) adjusted = adjusted.withoutShadow();
                }
                return visitor.accept(index, adjusted, codePoint);
            }
        });
    }

    public interface HoveredMessage {
        Text phaze$messageAt(double x, double y);
    }

    public void onVisibilityKey(int key) {
        if (isEnabled() && key >= 0 && visibilityKey.getKey() == key) {
            hidden = !hidden;
            vorga.phazeclient.api.system.hud.ExordiumAnimationBridge.requestImmediateCapture(
                    vorga.phazeclient.api.system.hud.ExordiumAnimationBridge.CHAT);
        }
    }

    public boolean isHidden() { return isEnabled() && hidden; }
    public void clearStacks() { recent.clear(); }

    public boolean copyMessage(double x, double y, boolean debug) {
        if (!isEnabled() || !copyChat.isValue() || hidden) return false;
        var client = MinecraftClient.getInstance();
        Text line = ((HoveredMessage) client.inGameHud.getChatHud()).phaze$messageAt(x, y);
        if (line == null) return false;
        var plain = new StringBuilder();
        line.visit((style, part) -> {
            if (!PhazeBadgeUtil.BADGE_FONT.equals(style.getFont())) plain.append(part);
            return Optional.empty();
        }, Style.EMPTY);
        String content = Formatting.strip(plain.toString());
        if (debug && client.world != null) {
            var ops = client.world.getRegistryManager().getOps(com.mojang.serialization.JsonOps.INSTANCE);
            content = net.minecraft.text.TextCodecs.CODEC.encodeStart(ops, line).result().map(Object::toString).orElse(content);
        }
        client.keyboard.setClipboard(content);
        client.inGameHud.setOverlayMessage(Text.literal(Lang.RU.equals(Lang.getActive()) ? "Сообщение скопировано" : "Message copied"), false);
        return true;
    }

    private Pattern wordFilter() {
        if (profanity.isSelected("Off")) return null;
        String key = profanity.getSelected() + ":" + blockedWords.getText();
        if (!key.equals(filterKey)) {
            var words = new java.util.ArrayList<String>();
            if (profanity.isSelected("Normal") || profanity.isSelected("High")) {
                words.add("(?<![\\p{L}\\p{N}_])(?:fuck(?:ing|ed)?|shit|bitch|asshole|cunt|бля(?:ть|дь)?|сука|хуй|пизда)(?![\\p{L}\\p{N}_])");
            }
            if (profanity.isSelected("High")) words.add("(?<![\\p{L}\\p{N}_])(?:damn|crap|idiot|stupid|moron|идиот|тупой|дебил)(?![\\p{L}\\p{N}_])");
            for (String value : blockedWords.getText().split(",")) if (!value.isBlank()) words.add(Pattern.quote(value.strip()));
            filter = words.isEmpty() ? null : Pattern.compile(String.join("|", words), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
            filterKey = key;
        }
        return filter;
    }

    public boolean longInputAllowed() {
        if (!isEnabled() || !longLocal.isValue()) return false;
        var client = MinecraftClient.getInstance();
        return client.isIntegratedServerRunning() && !client.getServer().isRemote();
    }

    public String filterOutgoing(String content) {
        if (!isEnabled() || content.startsWith("/")) return content;
        Pattern p = wordFilter();
        if (p == null) return content;
        Matcher matches = p.matcher(content);
        if (blockMessage.isValue()) return matches.find() ? "" : content;
        return matches.replaceAll(match -> "*".repeat(match.end() - match.start()));
    }

    public boolean discard(Text message) {
        if (!isEnabled()) return false;
        if (disableChat.isValue()) return true;
        Pattern p = wordFilter();
        return blockMessage.isValue() && p != null && p.matcher(message.getString()).find();
    }

    public Text formatMessage(ChatHud hud, Text source) {
        if (!isEnabled()) return source;
        var client = MinecraftClient.getInstance();
        String name = client.player == null ? "" : client.player.getGameProfile().name();
        String raw = source.getString();
        if (ping.isValue() && !name.isBlank() && raw.contains(name) && !name.equalsIgnoreCase(PhazeBadgeUtil.extractChatSender(raw))) {
            MentionHighlight mentions = MentionHighlight.getInstance();
            if ((!mentions.isEnabled() || !mentions.playSound.isValue()) && (!exact.isValue() || Pattern.compile("\\b" + Pattern.quote(name) + "\\b").matcher(raw).find())) {
                long now = Util.getMeasuringTimeMs();
                if (now - lastPing > 350) {
                    client.getSoundManager().play(PositionedSoundInstance.ui(SoundEvents.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, .6f));
                    lastPing = now;
                }
            }
        }
        boolean changeName = !name.isBlank() && raw.contains(name) && (tintName.isValue() || nameBold.isValue() || nameItalic.isValue()
                || nameUnderline.isValue() || nameStrike.isValue() || nameObfuscate.isValue());
        Pattern words = wordFilter();
        Text message = source;
        if (changeName || words != null && words.matcher(raw).find()) {
            // Visit with inherited styles so links, tooltips and server colors survive the split.
            MutableText result = Text.empty();
            boolean[] mask = new boolean[raw.length()];
            if (words != null) {
                Matcher matches = words.matcher(raw);
                while (matches.find()) java.util.Arrays.fill(mask, matches.start(), matches.end(), true);
            }
            int[] cursor = {0};
            source.visit((style, part) -> {
                int start = cursor[0];
                cursor[0] += part.length();
                int pos = 0;
                while (pos < part.length()) {
                    boolean blocked = mask[start + pos];
                    int end = pos + 1;
                    while (end < part.length() && mask[start + end] == blocked) end++;
                    String body = blocked ? "*".repeat(end - pos) : part.substring(pos, end);
                    int index = 0;
                    if (changeName && !blocked) {
                        int found;
                        while ((found = body.indexOf(name, index)) >= 0) {
                            if (found > index) result.append(Text.literal(body.substring(index, found)).setStyle(style));
                            result.append(Text.literal(name).setStyle(styleName(style)));
                            index = found + name.length();
                        }
                    }
                    if (index < body.length()) result.append(Text.literal(body.substring(index)).setStyle(style));
                    pos = end;
                }
                return Optional.empty();
            }, Style.EMPTY);
            message = result;
        }
        if (!collapseRepeats.isValue()) recent.clear();
        boolean stack = collapseRepeats.isValue() && !(ignoreBlank.isValue() && raw.isBlank())
                && !(ignoreBreak.isValue() && raw.matches("-+|▬+"));
        long now = Util.getMeasuringTimeMs();
        int count = 1;
        if (stack) {
            Stack old = recent.remove(raw);
            var access = (ChatHudAccessor) hud;
            var history = access.phaze$getMessages();
            if (old != null && !history.isEmpty()) {
                boolean consecutive = history.getFirst().content() == old.displayed();
                if (consecutive || timed.isValue() && now - old.millis() <= stackSeconds.getInt() * 1000L) {
                    for (int i = 0; i < history.size(); i++) {
                        if (history.get(i).content() != old.displayed()) continue;
                        history.remove(i);
                        removeWrappedLines(access.phaze$getVisibleMessages(), i);
                        count = old.count() + 1;
                        message = message.copy().append(Text.literal(" [x" + count + "]").formatted(Formatting.GRAY));
                        break;
                    }
                }
            }
        }
        if (timestamps.isValue()) message = withTimestamp(message);
        if (stack) {
            recent.put(raw, new Stack(message, now, count));
            while (recent.size() > Math.min(1024, getChatHistoryLimit())) recent.pollFirstEntry();
        }
        return message;
    }

    private Style styleName(Style style) {
        if (tintName.isValue()) style = style.withColor(nameColor.getColor() & 0xFFFFFF);
        if (nameBold.isValue()) style = style.withBold(true);
        if (nameItalic.isValue()) style = style.withItalic(true);
        if (nameUnderline.isValue()) style = style.withUnderline(true);
        if (nameStrike.isValue()) style = style.withStrikethrough(true);
        if (nameObfuscate.isValue()) style = style.withObfuscated(true);
        return style;
    }

    // Visible lines are stored newest first, with the final wrapped row first in each group.
    static void removeWrappedLines(List<ChatHudLine.Visible> lines, int target) {
        int start = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (!lines.get(i).endOfEntry()) continue;
            if (start >= 0) { lines.subList(start, i).clear(); return; }
            if (target-- == 0) start = i;
        }
        if (start >= 0) lines.subList(start, lines.size()).clear();
    }

    private Text withTimestamp(Text message) {
        String format = (twelve.isValue() ? "h:mm" : "HH:mm") + (seconds.isValue() ? ":ss" : "") + (amPm.isValue() ? " a" : "");
        String time = LocalTime.now().format(DateTimeFormatter.ofPattern(format));
        MutableText stamp = Text.empty().setStyle(Style.EMPTY.withBold(timeBold.isValue()).withItalic(timeItalic.isValue()));
        if (brackets.isValue()) stamp.append(Text.literal("[").withColor(bracketColor.getColor() & 0xFFFFFF));
        stamp.append(Text.literal(time).withColor(timeColor.getColor() & 0xFFFFFF));
        if (brackets.isValue()) stamp.append(Text.literal("]").withColor(bracketColor.getColor() & 0xFFFFFF));
        stamp.append(" ");
        MutableText result = Text.empty();
        if (!message.getSiblings().isEmpty() && PhazeBadgeUtil.BADGE_FONT.equals(message.getSiblings().getFirst().getStyle().getFont())) {
            MutableText body = message.copy();
            result.append(body.getSiblings().removeFirst());
            message = body;
        }
        return result.append(stamp).append(message);
    }

    public boolean shouldCopyScreenshot() {
        return isEnabled() && screencopy.isValue();
    }

    public int getChatHistoryLimit() {
        if (!isEnabled() || !longerHistory.isValue()) {
            return 100;
        }
        return unlimited.isValue() ? Integer.MAX_VALUE : Math.max(100, Math.min(Short.MAX_VALUE, historyLimit.getInt()));
    }

    public String maybeAntiCaps(String message) {
        if (!isEnabled() || !antiCaps.isValue() || message == null) {
            return message;
        }
        if (message.isEmpty() || message.startsWith("/")) {
            return message;
        }
        int upper = 0;
        int alpha = 0;
        for (int i = 0; i < message.length(); i++) {
            char c = message.charAt(i);
            if (Character.isLetter(c)) {
                alpha++;
                if (Character.isUpperCase(c)) {
                    upper++;
                }
            }
        }
        if (alpha == 0) {
            return message;
        }
        if (((float) upper / alpha) >= ANTI_CAPS_THRESHOLD) {
            return message.toLowerCase(java.util.Locale.ROOT);
        }
        return message;
    }

    public void copyImageToClipboardAsync(NativeImage image, Consumer<Text> messageReceiver) {
        if (image == null) {
            return;
        }
        long now = System.currentTimeMillis();
        long previous = lastClipboardWriteMs.get();
        if (now - previous < 250L) {
            return;
        }
        lastClipboardWriteMs.set(now);

        int width = image.getWidth();
        int height = image.getHeight();
        if (width <= 0 || height <= 0) {
            return;
        }

        NativeImageGetColorInvoker invoker = (NativeImageGetColorInvoker) (Object) image;

        Thread t = new Thread(() -> {
            try {
                if (!phaze$nativeClipboardBroken) {
                    try {
                        byte[] rgba = phaze$toNativeRgbaBytes(image, invoker, width, height);
                        phaze$copyNative(width, height, rgba);
                        return;
                    } catch (UnsatisfiedLinkError e) {
                        phaze$nativeClipboardBroken = true;
                    }
                }
                if (!phaze$copyViaWindowsClipboardBridgeNativeImage(image)) {
                    phaze$sendClipboardError(messageReceiver, Lang.RU.equals(Lang.getActive())
                            ? "Screencopy: не удалось скопировать изображение — основной способ и резервный мост недоступны"
                            : "Screencopy Failed: native + bridge unavailable");
                }
            } catch (Throwable err) {
                phaze$sendClipboardError(messageReceiver, (Lang.RU.equals(Lang.getActive())
                        ? "Screencopy: не удалось скопировать изображение: "
                        : "Screencopy Failed: ") + err);
            }
        }, "Phaze-Screencopy");
        t.setDaemon(true);
        t.start();
    }

    private void phaze$sendClipboardError(Consumer<Text> messageReceiver, String message) {
        if (messageReceiver == null) return;
        long now = System.currentTimeMillis();
        long last = lastClipboardErrorMs.get();
        if (now - last < 3000L) return;
        lastClipboardErrorMs.set(now);
        messageReceiver.accept(Text.literal(message).formatted(Formatting.RED));
    }

    private static Clipboard phaze$getNativeClipboard() {
        Clipboard local = phaze$nativeClipboard;
        if (local != null) return local;
        synchronized (ChatHelper.class) {
            if (phaze$nativeClipboard == null) {
                phaze$nativeClipboard = new Clipboard();
            }
            return phaze$nativeClipboard;
        }
    }

    private static void phaze$copyNative(int width, int height, byte[] rgba) {
        ImageData data = new ImageData(width, height, rgba);
        try {
            phaze$getNativeClipboard().setImage(data);
        } finally {
            data.close();
        }
    }

    private static byte[] phaze$toNativeRgbaBytes(NativeImage image, NativeImageGetColorInvoker invoker, int width, int height) {
        java.nio.ByteBuffer imageBytes = java.nio.ByteBuffer
                .allocate(width * height * 4)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                imageBytes.putInt(invoker.phaze$invokeGetColor(x, y));
            }
        }
        return imageBytes.array();
    }

    private static boolean phaze$copyViaWindowsClipboardBridgeNativeImage(NativeImage image) throws Exception {
        String os = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT);
        if (!os.contains("win")) return false;
        Path temp = Files.createTempFile("phaze_screencopy_", ".png");
        try {
            image.writeTo(temp);
            String p = temp.toAbsolutePath().toString().replace("'", "''");
            String script =
                    "$path='" + p + "'; " +
                    "Add-Type -AssemblyName PresentationCore; " +
                    "$fs=[System.IO.File]::OpenRead($path); " +
                    "try { " +
                    "$dec=[System.Windows.Media.Imaging.PngBitmapDecoder]::new($fs,[System.Windows.Media.Imaging.BitmapCreateOptions]::PreservePixelFormat,[System.Windows.Media.Imaging.BitmapCacheOption]::OnLoad); " +
                    "[System.Windows.Clipboard]::SetImage($dec.Frames[0]); " +
                    "} finally { $fs.Close() }";
            Process proc = new ProcessBuilder("powershell.exe", "-NoProfile", "-STA", "-Command", script)
                    .redirectErrorStream(true)
                    .start();
            return proc.waitFor() == 0;
        } finally {
            try { Files.deleteIfExists(temp); } catch (Throwable ignored) {}
        }
    }

}
