package vorga.phazeclient.base.util;

import com.google.gson.JsonObject;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import static vorga.phazeclient.base.util.VersionPeer.LEGACY;

/**
 * Compiled once per protocol version. Keep calls on the public API common to both messengers.
 * The two processes share only step markers, IDs and the loopback server.
 */
public final class MessengerVersionScenario {
    private static final String SELF = LEGACY ? "v1.3" : "current";
    private static final String OTHER = LEGACY ? "current" : "v1.3";
    private final Path directory;
    private final int port;
    private MessengerService client;
    private String friendId;
    private long lastSent;

    MessengerVersionScenario(Path directory, int port) {
        this.directory = directory;
        this.port = port;
    }

    public static void main(String[] args) throws Exception {
        if (!LEGACY) throw new AssertionError("Expected the isolated v1.3 fixture on the child classpath");
        Path dir = Path.of("").toAbsolutePath();
        for (Class<?> type : List.of(MessengerService.class, ChatIdentity.class, PhazeHttpTransport.class)) {
            var location = type.getProtectionDomain().getCodeSource().getLocation();
            if (!Files.isSameFile(dir, Path.of(location.toURI()))) throw new AssertionError("Wrong class " + type);
        }
        new MessengerVersionScenario(dir, Integer.parseInt(args[0])).run();
    }

    void run() throws Exception {
        try {
            connect();
            String user = client.getCurrentUser().id();
            friendId = exchange("login", user);
            check(!user.equals(friendId), "Test users must be distinct");
            friends("friends");
            globalMessage();
            String chat = directMessages();
            String group = groupMessages();
            if (LEGACY) {
                restart(user);
                until("initial history", () -> has(group, "Привет команде") && has(chat, "Новый клиент")
                        && client.sharedPoints().size() == 1 && client.isFriend(friendId));
            }
            sync("restart");
            blockAndRestore(chat);
            String fresh = removeAndRestore(chat);
            if (LEGACY) {
                restart(user);
                until("restored history", () -> has(fresh, "После возвращения") && has(group, "Привет команде"));
                check(client.getMessages(chat).isEmpty() && client.getConversations().size() == 1
                        && client.sharedPoints().isEmpty(), "Deleted direct leaked into bootstrap");
            }
            sync("history");
        } finally {
            if (client != null) client.stop();
        }
    }

    private void connect() throws Exception {
        client = VersionPeer.open(port);
        client.start();
        until("connect", () -> VersionPeer.ready(client) && client.getCurrentUser() != null);
        check(client.getCurrentUser().username().equals(LEGACY ? "LegacyPhaze" : "CurrentPhaze"), "Wrong user");
    }

    private void restart(String expectedId) throws Exception {
        client.stop();
        connect();
        check(expectedId.equals(client.getCurrentUser().id()), "User changed across restart");
    }

    private void friends(String step) throws Exception {
        if (LEGACY) {
            success("request", done -> client.sendFriendRequest(friendId, done));
        } else {
            until("request event", () -> client.getRequests().stream().anyMatch(r -> r.requesterId().equals(friendId)));
            client.acceptFriendRequest(client.getRequests().stream().filter(r -> r.requesterId().equals(friendId))
                    .findFirst().orElseThrow().id());
        }
        until("friendship", () -> client.isFriend(friendId));
        sync(step);
    }

    private void globalMessage() throws Exception {
        if (LEGACY) send("global", done -> client.sendGlobal("Привет из 1.3", done));
        until("global delivery", () -> {
            var messages = List.copyOf(client.getGlobalMessages());
            return messages.size() == 1 && "Привет из 1.3".equals(messages.getFirst().text());
        });
        sync("global");
    }

    private String directMessages() throws Exception {
        String chat = open("first");
        client.selectConversation(chat);
        sync("selected");
        if (!LEGACY) send("direct", done -> client.send(chat, "Новый клиент", done));
        until("first direct", () -> has(chat, "Новый клиент"));
        sync("received");
        if (LEGACY) send("reply", done -> client.send(chat, "Старый клиент", done));
        until("reply", () -> has(chat, "Старый клиент") && client.getMessages(chat).size() == 2);
        sync("reply");
        if (!LEGACY) {
            var point = new JsonObject();
            point.addProperty("type", "waypoint");
            point.addProperty("serverKey", "b".repeat(64));
            point.addProperty("dimension", "minecraft:overworld");
            point.addProperty("x", 7);
            point.addProperty("y", 60);
            point.addProperty("z", 84);
            send("point", done -> client.sendWithAttachment(chat, "Место", point, done));
        }
        until("incoming point", () -> client.sharedPoints().size() == 1
                && client.sharedPoints().getFirst().message().attachment().x() == 7);
        sync("point");
        return chat;
    }

    private String groupMessages() throws Exception {
        String group;
        if (LEGACY) {
            group = id("create group", done -> client.createGroup("Team", List.of(friendId), done));
        } else {
            until("group invite", () -> !client.getGroupInvites().isEmpty());
            long invite = client.getGroupInvites().getFirst().id();
            group = id("join group", done -> client.acceptGroupInvite(invite, done));
        }
        until("membership", () -> client.getGroup(group) != null && client.getGroup(group).member(friendId) != null);
        check(exchange("group", group).equals(group), "Different group IDs");
        if (LEGACY) send("group", done -> client.send(group, "Привет команде", done));
        until("group message", () -> has(group, "Привет команде"));
        sync("group-message");
        return group;
    }

    private void blockAndRestore(String chat) throws Exception {
        if (!LEGACY) client.blockUser(friendId);
        until("block", () -> LEGACY ? client.isBlockedBy(friendId) : client.isBlocked(friendId));
        check(has(chat, "Старый клиент"), "Block lost history");
        sync("blocked");
        if (!LEGACY) success("unblock", done -> client.unblockUser(friendId, done));
        until("unblock", () -> LEGACY ? !client.isBlockedBy(friendId) : !client.isBlocked(friendId));
        sync("unblocked");
        friends("resume");
        check(chat.equals(open("reopen")), "Block changed direct ID");
        sync("retained");
    }

    private String removeAndRestore(String chat) throws Exception {
        if (!LEGACY) success("remove", done -> client.removeFriend(friendId, done));
        until("remove friendship", () -> !client.isFriend(friendId));
        if (!LEGACY) until("remove history", () -> client.getMessages(chat).isEmpty());
        sync("removed");
        friends("again");
        String fresh = open("new-direct");
        check(!fresh.equals(chat) && client.getMessages(fresh).isEmpty(), "Reattached deleted history");
        sync("empty");
        if (LEGACY) send("fresh message", done -> client.send(fresh, "После возвращения", done));
        until("new sequence", () -> {
            var messages = List.copyOf(client.getMessages(fresh));
            return messages.size() == 1 && messages.getFirst().sequence() == 1
                    && "После возвращения".equals(messages.getFirst().text());
        });
        sync("new-history");
        return fresh;
    }

    private String open(String step) throws Exception {
        String chat = id(step, done -> client.openConversation(friendId, done));
        check(exchange(step, chat).equals(chat), "Different direct IDs at " + step);
        return chat;
    }

    private boolean has(String chat, String text) {
        return client.getMessages(chat).stream().anyMatch(m -> text.equals(m.text()));
    }

    private void send(String name, Consumer<Consumer<Boolean>> action) throws Exception {
        // Respect the real five-second slow mode. Do not change server limits for a test.
        if (lastSent != 0) TimeUnit.NANOSECONDS.sleep(TimeUnit.MILLISECONDS.toNanos(5150) - (System.nanoTime() - lastSent));
        success(name, action);
        lastSent = System.nanoTime();
    }

    private void success(String name, Consumer<Consumer<Boolean>> action) throws Exception {
        var result = new CompletableFuture<Boolean>();
        action.accept(result::complete);
        check(Boolean.TRUE.equals(result.get(10, TimeUnit.SECONDS)), name);
    }

    private String id(String name, Consumer<Consumer<String>> action) throws Exception {
        var result = new CompletableFuture<String>();
        action.accept(result::complete);
        String id = result.get(10, TimeUnit.SECONDS);
        check(id != null && !id.isBlank(), name);
        return id;
    }

    private void sync(String step) throws Exception {
        exchange(step, "");
    }

    private String exchange(String step, String value) throws Exception {
        Path temporary = directory.resolve(SELF + "-writing");
        Files.writeString(temporary, value);
        Files.move(temporary, directory.resolve(SELF + "-" + step), StandardCopyOption.ATOMIC_MOVE);
        Path remote = directory.resolve(OTHER + "-" + step);
        until("peer at " + step, () -> Files.exists(remote));
        if (!LEGACY) System.out.println("Confirmed v1.3 and current client at " + step);
        return Files.readString(remote);
    }

    private void until(String operation, BooleanSupplier ready) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (!ready.getAsBoolean()) {
            check(System.nanoTime() - end < 0, operation);
            Thread.sleep(15);
        }
    }

    private void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(SELF + " " + message + " (" + client.getStatus()
                + ", global rows " + client.getGlobalMessages().size() + ")");
    }
}
