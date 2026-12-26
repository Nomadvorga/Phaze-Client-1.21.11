package vorga.phazeclient.implement.messenger;

import com.google.gson.JsonObject;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.screen.multiplayer.ConnectScreen;
import net.minecraft.client.network.ServerAddress;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.entity.Entity;
import net.minecraft.text.Text;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import vorga.phazeclient.base.util.MessengerPrefs;
import vorga.phazeclient.base.util.MessengerService;
import vorga.phazeclient.base.util.ServerUtil;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Objects;

public final class ChatWorld {
    private static final long TEAMMATE_REFRESH_TICKS = 30L * 20L;
    private static final double PING_RANGE = 160.0D;
    public static final int PING_COLOR = 0xFFFFD166;
    public static final int ADMIN_PING_COLOR = 0xFFFF4F4F;

    public record Point(String serverKey, String realm, String dimension, int x, int y, int z) {
        public boolean matchesWorld(String key, String currentRealm) {
            return serverKey != null && serverKey.equals(key) && Objects.equals(realm, currentRealm);
        }
    }

    private static volatile Point lastDeath;
    private static boolean wasDead;
    private static long ticks;
    private static String cachedHost;
    private static String cachedKey;
    private static String cachedRealmHost;
    private static String cachedRealm;
    private static String cachedRealmKey;

    private ChatWorld() {
    }

    public static String serverKey() {
        String host = ServerUtil.currentEndpoint().worldAddress();
        if (host == null || host.isBlank()) return null;
        if (host.equals(cachedHost)) return cachedKey;
        String key = keyOf(host);
        if (key == null) return null;
        cachedKey = key;
        cachedHost = host;
        return key;
    }

    public static String keyOf(String host) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(("phaze-server-v1:" + host).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception unavailable) {
            return null;
        }
    }

    public static String realm() {
        return AnarchyDetector.current();
    }

    public static String worldKey() {
        String server = serverKey();
        String realm = realm();
        if (server == null || realm == null) return server;
        String host = cachedHost;
        if (realm.equals(cachedRealm) && host.equals(cachedRealmHost)) return cachedRealmKey;
        String key = keyOf(host + "#" + realm);
        if (key == null) return server;
        cachedRealmKey = key;
        cachedRealm = realm;
        cachedRealmHost = host;
        return key;
    }

    /** Pre-port split keys are meaningful only for unambiguous DNS names and IPv4. */
    public static String legacyWorldKey() {
        var endpoint = ServerUtil.currentEndpoint();
        if (endpoint.host().equals(endpoint.worldAddress()) || endpoint.host().contains(":")) return null;
        String realm = realm();
        return keyOf(realm == null ? endpoint.host() : endpoint.host() + "#" + realm);
    }

    public static String serverLabel() {
        return label(nameableHost(), realm());
    }

    public static String label(String host, String realm) {
        if (host == null) return realm;
        return realm == null ? host : host + " · " + realm;
    }

    public static String nameableHost() {
        String host = ServerUtil.currentEndpoint().worldAddress();
        return host != null && host.length() <= 253 && MessengerService.HOST.matcher(host).matches() ? host : null;
    }

    public static String dimension() {
        MinecraftClient client = MinecraftClient.getInstance();
        return client.world == null ? null : client.world.getRegistryKey().getValue().toString();
    }

    public static Point here() {
        MinecraftClient client = MinecraftClient.getInstance();
        String key = serverKey();
        String dimension = dimension();
        if (client.player == null || key == null || dimension == null) return null;
        BlockPos pos = client.player.getBlockPos();
        return new Point(key, realm(), dimension, pos.getX(), pos.getY(), pos.getZ());
    }

    public static final int TEAMMATE_COLOR = 0x7CE38B;

    public static boolean isTeammate(String nickname) {
        if (nickname == null || nickname.isEmpty() || !MessengerPrefs.get().highlightTeammates()) return false;
        var teammates = MessengerService.getInstance().getTeammates();
        return !teammates.isEmpty() && teammates.contains(nickname.toLowerCase(java.util.Locale.ROOT));
    }

    public static Point lastDeath() {
        Point death = lastDeath;
        return death != null && death.matchesWorld(serverKey(), realm()) ? death : null;
    }

    public static boolean isHere(String serverKey, String dimension) {
        return serverKey != null && serverKey.equals(serverKey()) && dimension != null && dimension.equals(dimension());
    }

    public static JsonObject attachment(String type, Point point) {
        return attachment(type, point, -1, -1);
    }

    public static JsonObject attachment(String type, Point point, int color, int display) {
        return attachment(type, point, color, display, nameableHost());
    }

    public static JsonObject attachment(String type, Point point, int color, int display, String server) {
        JsonObject object = new JsonObject();
        object.addProperty("type", type);
        object.addProperty("serverKey", point.serverKey());
        object.addProperty("dimension", point.dimension());
        object.addProperty("x", point.x());
        object.addProperty("y", point.y());
        object.addProperty("z", point.z());
        if (server != null && MessengerService.HOST.matcher(server).matches() && point.serverKey().equals(keyOf(server))) {
            object.addProperty("server", server);
        }
        if (AnarchyDetector.isValidLabel(point.realm())) object.addProperty("realm", point.realm());
        if (color >= 0) object.addProperty("color", color & 0xFFFFFF);
        if (display >= 0) object.addProperty("display", display & 15);
        return object;
    }

    public static void tick(MinecraftClient client, KeyBinding pingKey) {
        ticks++;
        AnarchyDetector.tick(client);
        if (client.player != null) {
            boolean dead = client.player.isDead() || client.player.getHealth() <= 0.0F;
            if (dead && !wasDead) lastDeath = here();
            wasDead = dead;
        } else {
            wasDead = false;
        }

        MessengerService service = MessengerService.getInstance();
        if (service.getSelectedConversation() != null
                && !(client.currentScreen instanceof vorga.phazeclient.implement.menu.MenuScreen)) {
            service.selectConversation(null);
        }
        boolean onServer = client.world != null && serverKey() != null;
        if (!onServer || !MessengerPrefs.get().highlightTeammates()) {
            if (!service.getTeammates().isEmpty()) service.clearTeammates();
        } else if (ticks % TEAMMATE_REFRESH_TICKS == 1L) {
            service.refreshTeammatesAsync();
        }

        while (pingKey.wasPressed()) {
            if (client.currentScreen == null) sendPing(client);
        }
    }

    private static void sendPing(MinecraftClient client) {
        Entity camera = client.getCameraEntity();
        String key = serverKey();
        String dimension = dimension();
        if (camera == null || key == null || dimension == null) return;
        HitResult hit = camera.raycast(PING_RANGE, 1.0F, false);
        if (!(hit instanceof BlockHitResult block) || hit.getType() != HitResult.Type.BLOCK) return;
        BlockPos pos = block.getBlockPos();
        MessengerService.getInstance().sendPing(key, dimension, pos.getX(), pos.getY(), pos.getZ());
    }

    public static void join(String address, String name) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (address == null || address.isBlank() || !ServerAddress.isValid(address)) return;
        client.execute(() -> {
            if (client.world != null) {
                boolean singleplayer = client.isInSingleplayer();
                client.world.disconnect(Text.translatable("menu.disconnect"));
                if (singleplayer) client.disconnectWithSavingScreen();
                else client.disconnectWithProgressScreen();
            }
            ServerInfo info = new ServerInfo(name == null ? address : name, address, ServerInfo.ServerType.OTHER);
            ConnectScreen.connect(new TitleScreen(), client, ServerAddress.parse(address), info, false, null);
        });
    }
}
