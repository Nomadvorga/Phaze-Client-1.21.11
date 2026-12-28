package vorga.phazeclient.implement.menu.components.implement.other;

import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.base.util.MessengerService;
import vorga.phazeclient.implement.menu.MenuStyle;

import java.util.Set;

/** Owns per-view, short-lived notices and maps service statuses to localised messages. */
final class MessengerFeedback {
    private ActionMessage actionMessage;
    private ActionMessage inputNotice;

    static final long MESSAGE_VISIBLE_MS = 5_000L;
    private static final Set<String> NON_ERROR_STATUSES = Set.of(
            "Online", "Offline", "Messenger reconnecting", "Friend request sent", "Friend request pending",
            "Friend added", "Friend removed", "Friend request declined", "User unblocked");
    static final int ERROR_COLOR = 0xFFE76868;
    static final int NOTICE_COLOR = 0xFFE8C468;

    record ActionMessage(String text, int color, long shownAt) {}

    void clearAction() { actionMessage = null; }
    void clearInput() { inputNotice = null; }
    ActionMessage activeAction() { return visible(actionMessage); }
    ActionMessage activeInputNotice() { return visible(inputNotice); }

    private static ActionMessage visible(ActionMessage notice) {
        return notice != null && System.currentTimeMillis() - notice.shownAt() < MESSAGE_VISIBLE_MS ? notice : null;
    }

    void showFriendResult(boolean success, String status) {
        long now = System.currentTimeMillis();
        actionMessage = success ? friendRequestNotice(status, now) : friendRequestFailure(status, now);
    }

    void showActionError(String text) {
        actionMessage = new ActionMessage(text, ERROR_COLOR, System.currentTimeMillis());
    }

    void showInputNotice(String text) {
        inputNotice = new ActionMessage(text, ERROR_COLOR, System.currentTimeMillis());
    }

    void showActionResult(boolean success, String status) {
        if (success) actionMessage = null;
        else showActionError(actionErrorFor(status));
    }

    static String pointErrorFor(String status) {
        if (status != null && status.contains("slow_down")) return Lang.t("messenger.error_slowdown");
        if ("Chat server is outdated".equals(status)) return Lang.t("messenger.error_point_server");
        return Lang.t("messenger.error_point");
    }

    static ActionMessage friendRequestNotice(String status, long now) {
        if ("Friend added".equals(status)) return new ActionMessage(Lang.t("messenger.friend_added"), MenuStyle.ACCENT_GREEN, now);
        if ("Friend request pending".equals(status)) {
            return new ActionMessage(Lang.t("messenger.friend_request_already_sent"), NOTICE_COLOR, now);
        }
        return new ActionMessage(Lang.t("messenger.friend_request_sent"), MenuStyle.ACCENT_GREEN, now);
    }

    static ActionMessage friendRequestFailure(String status, long now) {
        if (MessengerService.FRIEND_REQUEST_SELF.equals(status)) {
            return new ActionMessage(Lang.t("messenger.friend_request_self"), NOTICE_COLOR, now);
        }
        return new ActionMessage(actionErrorFor(status), ERROR_COLOR, now);
    }

    static String inputErrorFor(String status, long changedAt, long now) {
        if (status == null || NON_ERROR_STATUSES.contains(status) || isFriendActionStatus(status)) return null;
        if (now - changedAt >= MESSAGE_VISIBLE_MS) return null;
        if (status.equals(MessengerService.BLOCKED_BY_RECIPIENT)) return Lang.t("messenger.error_blocked_by");
        if (status.equals(MessengerService.RECIPIENT_BLOCKED)) return Lang.t("messenger.error_recipient_blocked");
        if (status.startsWith(MessengerService.MESSAGE_BLOCKED)) {
            return moderationText(status.substring(MessengerService.MESSAGE_BLOCKED.length()));
        }
        if (status.equals("chat_slow_down")) return Lang.t("messenger.error_slowmode");
        if (status.equals("Chat server is outdated")) return Lang.t("messenger.error_server");
        if (status.equals("User blocked")) return Lang.t("messenger.error_blocked_user");
        return Lang.t("messenger.error_send");
    }

    static String moderationText(String reason) {
        return Lang.t(switch (reason) {
            case "spam" -> "messenger.mod_spam";
            case "repeated_flood" -> "messenger.mod_flood";
            case "abusive_content" -> "messenger.mod_abuse";
            case "politics" -> "messenger.mod_politics";
            case "hate" -> "messenger.mod_hate";
            case "advertising" -> "messenger.mod_ads";
            default -> "messenger.error_blocked";
        });
    }

    static boolean isModerationStatus(String status) {
        return status != null && status.startsWith(MessengerService.MESSAGE_BLOCKED);
    }

    private static boolean isFriendActionStatus(String status) {
        return status.startsWith("friend_") || status.startsWith("group_") || status.equals("too_many_pending_requests")
                || status.equals("Friend request failed") || status.equals("Request failed")
                || status.equals("Group failed") || status.equals("invalid_group_name")
                || status.equals("lookup_slow_down") || status.equals("Player not found")
                || status.equals("user_not_found") || status.equals("invalid_username");
    }

    static String actionErrorFor(String status) {
        if (status == null || NON_ERROR_STATUSES.contains(status)) return Lang.t("messenger.error_action");
        if (status.equals("group_too_many_groups")) return Lang.t("messenger.error_too_many_groups");
        if (status.equals("group_group_full")) return Lang.t("messenger.error_group_full");
        if (status.equals("group_not_friend")) return Lang.t("messenger.error_not_friend");
        if (status.equals("invalid_group_name")) return Lang.t("messenger.error_group_name");
        if (status.equals("group_slow_down") || status.equals("lookup_slow_down")) return Lang.t("messenger.error_slowdown");
        if (status.equals("group_forbidden") || status.equals("group_already_member")) {
            return Lang.t("messenger.error_group_forbidden");
        }
        if (status.contains("conversation_forbidden")) return Lang.t("messenger.error_friend_required");
        if (status.contains("friend_target_unavailable")) return Lang.t("messenger.error_friend_unavailable");
        if (status.contains("friend_request_slow_down")) return Lang.t("messenger.error_friend_slowdown");
        if (status.contains("too_many_pending_requests")) return Lang.t("messenger.error_too_many_requests");
        if (status.contains("blocked") || status.contains("forbidden")) return Lang.t("messenger.error_blocked_user");
        if (status.contains("not_found") || status.contains("not found") || status.equals("invalid_username")) {
            return Lang.t("messenger.error_user_not_found");
        }
        if (status.contains("already_friends") || status.contains("pending")) return Lang.t("messenger.error_already_friend");
        return Lang.t("messenger.error_action");
    }
}
