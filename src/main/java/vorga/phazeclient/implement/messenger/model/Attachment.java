package vorga.phazeclient.implement.messenger.model;

public record Attachment(String type, String serverKey, String dimension, int x, int y, int z, String configId,
                         String server, int color, int display, String realm) {
    public boolean isPoint() {
        return "waypoint".equals(type) || "death".equals(type);
    }
}
