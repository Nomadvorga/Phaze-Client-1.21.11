package vorga.phazeclient.implement.messenger.model;

public record Notice(NoticeKind kind, String username, String text, String conversationId, Ping ping) {}
