package vorga.phazeclient.implement.messenger.model;

public record FriendRequest(long id, String requesterId, String requesterUsername,
                            String targetId, String targetUsername, String status,
                            long createdAt) {}
