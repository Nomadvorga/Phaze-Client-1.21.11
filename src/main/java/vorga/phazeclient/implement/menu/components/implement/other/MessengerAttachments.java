package vorga.phazeclient.implement.menu.components.implement.other;

import com.google.gson.JsonObject;
import vorga.phazeclient.api.system.font.msdf.MsdfFonts;
import vorga.phazeclient.implement.messenger.model.Attachment;
import vorga.phazeclient.implement.messenger.model.ChatUser;
import vorga.phazeclient.implement.messenger.model.Message;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.base.util.MessengerPrefs;
import vorga.phazeclient.base.util.MessengerService;
import vorga.phazeclient.implement.config.ConfigManager;
import vorga.phazeclient.implement.menu.MenuScreen;
import vorga.phazeclient.implement.messenger.ChatWorld;
import vorga.phazeclient.implement.waypoints.Waypoint;
import vorga.phazeclient.implement.waypoints.WaypointStore;

import java.util.function.Consumer;
import java.util.function.Supplier;

import static vorga.phazeclient.implement.menu.components.implement.other.MessageTimeline.ATTACH_HEIGHT;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerFeedback.pointErrorFor;

/** Attachment actions retain their original chat. Only a still-visible editor can publish an error. */
final class MessengerAttachments {
    static final int OUTSIDE = -2;
    static final float ATTACH_MENU_ROW = 16.0F;
    private static final float ATTACH_MENU_WIDTH = 100.0F;
    private static final float ATTACH_BUTTON_HEIGHT = 14.0F;
    private static final int DEATH_POINT_COLOR = 0xFFFF6B6B;
    record AttachAction(String label, boolean enabled) {}

    private final Supplier<MessengerPrefs> preferences;
    private final Supplier<MenuScreen> menu;
    private final Supplier<ConfigManager> configs;
    private final MessengerService service;
    private final MessageComposer composer;
    private final MessengerActions.Channel point;
    private final Supplier<String> currentChat;
    private final Consumer<String> notice;

    MessengerAttachments(MessengerService service, MessageComposer composer, MessengerActions.Channel point,
                         Supplier<String> currentChat, Consumer<String> notice, Supplier<MessengerPrefs> preferences,
                         Supplier<MenuScreen> menu, Supplier<ConfigManager> configs) {
        this.preferences = preferences;
        this.menu = menu;
        this.configs = configs;
        this.service = service;
        this.composer = composer;
        this.point = point;
        this.currentChat = currentChat;
        this.notice = notice;
    }

    static String attachmentDetail(Attachment attachment) {
        if ("config".equals(attachment.type())) return Lang.t("messenger.config_card") + " · " + attachment.configId();
        String detail = attachment.x() + " " + attachment.y() + " " + attachment.z();
        String dimension = dimensionLabel(attachment.dimension());
        if (dimension != null) detail = detail + " · " + dimension;
        String where = ChatWorld.label(attachment.server(), attachment.realm());
        return where == null ? detail : detail + " · " + where;
    }

    private static String dimensionLabel(String dimension) {
        return switch (dimension) {
            case "minecraft:overworld" -> Lang.t("messenger.dim_overworld");
            case "minecraft:the_nether" -> Lang.t("messenger.dim_nether");
            case "minecraft:the_end" -> Lang.t("messenger.dim_end");
            default -> null;
        };
    }

    AttachAction attachmentAction(Message message) {
        Attachment attachment = message.attachment();
        if ("config".equals(attachment.type())) return new AttachAction(Lang.t("messenger.config_apply"), true);
        if (attachment.serverKey() == null || attachment.dimension() == null) {
            return new AttachAction(Lang.t("messenger.point_elsewhere"), false);
        }
        if (service.isSelf(message.senderId())) return new AttachAction(Lang.t("messenger.point_edit"), true);
        boolean hidden = preferences.get().isPointHidden(message.id());
        return new AttachAction(Lang.t(hidden ? "messenger.point_show" : "messenger.point_hide"), true);
    }

    static float[] attachmentButton(MessageTimeline.Row view, String label, float cardX, float cardY, float cardW) {
        if (!label.equals(view.actionLabel)) {
            view.actionLabel = label;
            view.actionWidth = Math.max(44.0F, MsdfFonts.bold().getWidth(label, 4.8F) + 14.0F);
        }
        float w = view.actionWidth;
        float inset = (ATTACH_HEIGHT - ATTACH_BUTTON_HEIGHT) / 2.0F;
        return new float[]{cardX + cardW - inset - w, cardY + inset, w, ATTACH_BUTTON_HEIGHT};
    }

    void runAttachment(Message message) {
        Attachment attachment = message.attachment();
        if ("config".equals(attachment.type())) {
            menu.get().openConfigImportModal(attachment.configId());
            return;
        }
        String world = attachment.serverKey();
        if (!WaypointStore.isValidWorldKey(world) || !WaypointStore.isValidDimension(attachment.dimension())) return;
        if (!service.isSelf(message.senderId())) {
            MessengerPrefs prefs = preferences.get();
            prefs.setPointHidden(message.id(), !prefs.isPointHidden(message.id()));
            return;
        }
        String conversationId = currentChat.get();
        if (conversationId == null) return;
        boolean death = "death".equals(attachment.type());
        int color = attachment.color() >= 0 ? 0xFF000000 | attachment.color()
                : death ? DEATH_POINT_COLOR : WaypointEditorModal.defaultColor();
        Waypoint card = new Waypoint(0L, WaypointStore.cleanName(message.text()), attachment.dimension(),
                attachment.x() + 0.5D, attachment.y(), attachment.z() + 0.5D, color, true, true, true, true,
                message.createdAt(), message.id());
        if (attachment.display() >= 0) card = card.withDisplayBits(attachment.display());
        String originalServer = attachment.server();
        menu.get().openWaypointCardEditor(world, attachment.realm(), card,
                ChatWorld.label(originalServer, attachment.realm()),
                (serverKey, realm, edited) -> {
                    String name = serverKey.equals(world) ? originalServer : ChatWorld.nameableHost();
                    ChatWorld.Point point = new ChatWorld.Point(serverKey, realm, edited.dimension(),
                            edited.blockX(), edited.blockY(), edited.blockZ());
                    service.editPoint(conversationId, message.id(), edited.name(),
                            ChatWorld.attachment(attachment.type(), point, edited.color() & 0xFFFFFF, edited.displayBits(), name),
                            pointResult(conversationId));
                },
                () -> service.deletePoint(conversationId, message.id(), pointResult(conversationId)));
    }


    static String[] attachLabels() {
        return new String[]{Lang.t("messenger.attach_here"), Lang.t("messenger.attach_death"), Lang.t("messenger.attach_config")};
    }

    boolean[] enabled() {
        boolean idle = composer.idle(System.currentTimeMillis());
        return new boolean[]{idle && ChatWorld.here() != null, idle && ChatWorld.lastDeath() != null, idle};
    }

    static float[] attachMenuRect(float contentX, float inputY) {
        float h = ATTACH_MENU_ROW * 3.0F + 4.0F;
        return new float[]{contentX, inputY - 4.0F - h, ATTACH_MENU_WIDTH, h};
    }

    static int itemAt(double x, double y, float contentX, float inputY) {
        float[] bounds = attachMenuRect(contentX, inputY);
        double localX = x - bounds[0];
        double localY = y - bounds[1];
        if (localX < 0 || localX > bounds[2] || localY < 0 || localY > bounds[3]) return OUTSIDE;
        if (localX < 2 || localX > bounds[2] - 2 || localY < 2 || localY >= bounds[3] - 2) return -1;
        return (int) ((localY - 2.0F) / ATTACH_MENU_ROW);
    }

    private Consumer<Boolean> pointResult(String conversationId) {
        return point.begin((success, status) -> {
            if (!success && conversationId.equals(currentChat.get())) notice.accept(pointErrorFor(status));
        });
    }

    void send(int index, String conversationId) {
        String input = composer.text();
        String caption = input.isBlank() ? attachLabels()[index] : input.strip();
        if (index == 0) {
            String serverKey = ChatWorld.serverKey();
            if (serverKey == null || ChatWorld.here() == null) return;
            menu.get().openWaypointSender(WaypointEditorModal.draftHere(input.isBlank() ? "" : caption), (key, realm, waypoint) -> {
                if (!composer.idle(System.currentTimeMillis()) || !conversationId.equals(currentChat.get())
                        || !serverKey.equals(key) || !serverKey.equals(ChatWorld.serverKey())) return;
                ChatWorld.Point point = new ChatWorld.Point(serverKey, realm, waypoint.dimension(),
                        waypoint.blockX(), waypoint.blockY(), waypoint.blockZ());
                service.sendWithAttachment(conversationId, waypoint.name(),
                        ChatWorld.attachment("waypoint", point, waypoint.color() & 0xFFFFFF, waypoint.displayBits()),
                        composer.beginSend());
            });
            return;
        }
        if (index == 1) {
            ChatWorld.Point point = ChatWorld.lastDeath();
            if (point == null) return;
            service.sendWithAttachment(conversationId, caption, ChatWorld.attachment("death", point), composer.beginSend());
            return;
        }
        ConfigManager manager = configs.get();
        if (manager.isProfileBusy()) {
            notice.accept(Lang.t("status.profile_busy"));
            return;
        }
        String configName = manager.getCurrentConfigName();
        ChatUser user = service.getCurrentUser();
        String author = user == null ? null : user.username();
        String label = input.isBlank() ? (configName == null || configName.isBlank() ? caption : configName) : caption;
        MessageComposer.Pending attempt = composer.beginSend();
        try {
            manager.exportConfigToStringAsync(configName)
                    .thenCompose(payload -> ConfigShareApi.upload(payload, author, null, configName))
                    .thenAccept(result -> {
                        if (result.error() != null) {
                            attempt.uploadFailed(result.error());
                            return;
                        }
                        JsonObject attachment = new JsonObject();
                        attachment.addProperty("type", "config");
                        attachment.addProperty("configId", result.value());
                        service.sendWithAttachment(conversationId, label, attachment, attempt);
                    }).exceptionally(failure -> {
                        attempt.uploadFailed();
                        return null;
                    });
        } catch (RuntimeException failure) {
            attempt.uploadFailed();
        }
    }
}
