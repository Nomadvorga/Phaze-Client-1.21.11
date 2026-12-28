package vorga.phazeclient.implement.messenger.model;

public record Ping(String userId, String username, String label, String serverKey, String dimension,
                   int x, int y, int z, long expiresAt) {}
