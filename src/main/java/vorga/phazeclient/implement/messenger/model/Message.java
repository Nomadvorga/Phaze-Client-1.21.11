package vorga.phazeclient.implement.messenger.model;

public record Message(long id, long sequence, String senderId, String senderUsername,
                      String text, Attachment attachment, long createdAt) {}
