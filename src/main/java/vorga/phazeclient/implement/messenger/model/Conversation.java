package vorga.phazeclient.implement.messenger.model;

public record Conversation(String id, String participantId, String username,
                           String lastText, long lastCreatedAt, int unreadCount) {
    public static final String GLOBAL_CONVERSATION_ID = "00000000000000000000000000000001";
}
