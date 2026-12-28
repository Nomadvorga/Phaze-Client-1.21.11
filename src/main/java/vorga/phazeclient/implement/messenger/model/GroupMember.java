package vorga.phazeclient.implement.messenger.model;

public record GroupMember(String id, String username, String role) {
    public boolean isOwner() {
        return "owner".equals(role);
    }

    public boolean isAdmin() {
        return "admin".equals(role);
    }
}
