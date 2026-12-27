package vorga.phazeclient.implement.features.modules.hud;

public final class ServerIconChecks {
    public static void main(String[] args) {
        ServerAddressHud hud = ServerAddressHud.getInstance();
        byte[] invalid = {1, 2, 3};
        try {
            check(hud.beginIconUpdate("first", invalid), "first decode");
            for (int frame = 0; frame < 1000; frame++) {
                check(!hud.beginIconUpdate("first", invalid), "failed decode retried each frame");
            }
            check(!hud.beginIconUpdate("first", invalid.clone()), "unchanged replacement bytes");
            check(hud.beginIconUpdate("first", new byte[]{4}), "new bytes after failed decode");
            check(!hud.beginIconUpdate("first", null), "icon removed");
            check(hud.beginIconUpdate("first", new byte[]{4}), "icon restored");
            check(hud.beginIconUpdate("second", new byte[]{4}), "new address");
            hud.resetConnectionState();
            check(hud.beginIconUpdate("second", new byte[]{4}), "reconnect or resource reload");
            System.out.println("Server icon cache checks passed");
        } finally {
            hud.resetConnectionState();
        }
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }
}
