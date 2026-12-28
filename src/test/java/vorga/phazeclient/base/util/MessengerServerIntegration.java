package vorga.phazeclient.base.util;

import com.google.gson.JsonObject;
import vorga.phazeclient.implement.messenger.MessengerSession.Account;
import vorga.phazeclient.implement.messenger.MessengerStream;
import vorga.phazeclient.implement.messenger.model.Message;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static vorga.phazeclient.base.util.MessengerLoopback.require;
import static vorga.phazeclient.base.util.MessengerLoopback.until;

/** Optional, real server contract. No game singleton, external URL, persistent account or on-disk DB. */
public final class MessengerServerIntegration {
    public static void main(String[] args) throws Exception {
        Process node = new ProcessBuilder("node", args[0], args[1])
                .redirectError(ProcessBuilder.Redirect.INHERIT).start();
        try {
            var ready = CompletableFuture.supplyAsync(() -> port(node));
            int port = ready.get(30, TimeUnit.SECONDS);
            if (args.length == 3) {
                MessengerV13Integration.run(java.nio.file.Path.of(args[2]), port);
            } else {
                run("http://127.0.0.1:" + port);
            }
        } finally {
            node.getOutputStream().close();
            if (!node.waitFor(5, TimeUnit.SECONDS)) {
                node.destroyForcibly().waitFor();
                throw new AssertionError("Local chat server did not release its resources");
            }
        }
        require(node.exitValue() == 0, "Local chat server exited with " + node.exitValue());
        if (args.length == 3) {
            System.out.println("Messenger v1.3 / v1.31 compatibility passed with a fresh local server");
            return;
        }
        System.out.println("Messenger server integration passed: signed sessions, friendship, global, private, "
                + "slow mode, read receipt, waypoint edit/delete, group invite, rename, history on restart, "
                + "block, removal and fresh direct after re-adding");
    }

    private static int port(Process node) {
        try {
            var reader = node.inputReader(StandardCharsets.UTF_8);
            for (String line; (line = reader.readLine()) != null; ) {
                if (line.startsWith("PHAZE_PORT=")) return Integer.parseInt(line.substring("PHAZE_PORT=".length()));
            }
            throw new AssertionError("Server exited before listening on loopback");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static Account account(String name) throws GeneralSecurityException {
        var keys = KeyPairGenerator.getInstance("Ed25519");
        var identity = new ChatIdentity(keys.generateKeyPair(), keys.generateKeyPair());
        return MessengerAccount.forIdentity(UUID.randomUUID().toString(), name, identity);
    }

    static MessengerService client(String address, Account account) {
        return new MessengerService(new MessengerHttp(() -> address, 10_000), () -> account,
                ignored -> {}, MessengerStream.Timing.DEFAULT);
    }

    private static void connect(MessengerService service) throws Exception {
        service.start();
        until(() -> service.isConnected() && !service.isSynchronizing(), "Login or initial chat snapshot failed");
    }

    private static void run(String address) throws Exception {
        Account bob = account("PhazeBob");
        MessengerService sender = client(address, account("PhazeAlice"));
        MessengerService peer = client(address, bob);
        try {
            connect(sender);
            connect(peer);
            String senderId = sender.getCurrentUser().id();
            String peerId = peer.getCurrentUser().id();
            require(!senderId.equals(peerId), "Identities must be independent");
            success("global", done -> sender.sendGlobal("@PhazeBob Привет 🧭", done));
            long globalSent = System.nanoTime();
            var limited = new CompletableFuture<Boolean>();
            sender.sendGlobal("Слишком быстро", limited::complete);
            require(Boolean.FALSE.equals(limited.get(5, TimeUnit.SECONDS))
                    && "chat_slow_down".equals(sender.getStatus()), "Server slow mode did not reach the client");
            until(() -> peer.getGlobalMessages().size() == 1
                    && peer.getGlobalMessages().equals(sender.getGlobalMessages()), "Global echo missing or duplicated");
            success("friend request", done -> sender.addFriendByUsername(bob.username(), done));
            until(() -> peer.getRequests().size() == 1, "No request delivered via SSE");
            peer.acceptFriendRequest(peer.getRequests().getFirst().id());
            until(() -> sender.isFriend(peerId) && peer.isFriend(senderId)
                    && peer.getRequests().isEmpty() && !sender.hasSentFriendRequest(peerId), "Friend lists diverged");

            String direct = id("direct", done -> sender.openConversation(peerId, done));
            waitForLimit(globalSent, 5);
            success("private", done -> sender.send(direct, "Координаты?", done));
            long privateSent = System.nanoTime();
            until(() -> sameMessage(sender, peer, direct, "Координаты?") && peer.getDirectUnread() == 1,
                    "Incoming direct message, history or unread count");
            peer.selectConversation(direct);
            until(() -> peer.getDirectUnread() == 0, "Reading a direct conversation did not clear unread");
            waitForLimit(privateSent, 5);
            long pointSent = verifyPoint(sender, peer, direct);

            String group = id("create group", done -> sender.createGroup("Группа", List.of(peerId), done));
            until(() -> peer.getGroupInvites().size() == 1, "No group invite delivered via SSE");
            long invite = peer.getGroupInvites().getFirst().id();
            require(group.equals(id("join group", done -> peer.acceptGroupInvite(invite, done))), "Wrong group");
            until(() -> sender.getGroup(group).member(peerId) != null && peer.getGroupInvites().isEmpty(),
                    "Accepted group membership missing");
            success("rename", done -> sender.renameGroup(group, "Группа 2", done));
            until(() -> "Группа 2".equals(peer.getGroup(group).name()), "Name not delivered to peer");
            success("group message", done -> peer.send(group, "Собрались", done));
            until(() -> sameMessage(sender, peer, group, "Собрались"), "Group messages differ");
            peer.stop();
            verifyRestart(sender, client(address, bob), peerId, direct, group, pointSent);
        } finally {
            peer.stop();
            sender.stop();
        }
    }

    private static void verifyRestart(MessengerService sender, MessengerService restarted, String peerId,
                                      String direct, String group, long pointSent) throws Exception {
        try {
            connect(restarted);
            until(() -> peerId.equals(restarted.getCurrentUser().id()) && restarted.isFriend(sender.getCurrentUser().id())
                    && restarted.getGlobalMessages().size() == 1
                    && restarted.getGlobalMessages().equals(sender.getGlobalMessages())
                    && sameMessage(sender, restarted, direct, "Координаты?") && restarted.getDirectUnread() == 0
                    && restarted.sharedPoints().isEmpty() && sameMessage(sender, restarted, group, "Собрались"),
                    "Restart lost identity, friendship or history, or restored deleted point/unread");
            sender.blockUser(peerId);
            until(() -> sender.isBlocked(peerId) && restarted.isBlockedBy(sender.getCurrentUser().id()),
                    "Block did not reach both sides");
            require(sameMessage(sender, restarted, direct, "Координаты?"), "Block must retain private history");
            success("unblock", done -> sender.unblockUser(peerId, done));
            until(() -> !sender.isBlocked(peerId) && !restarted.isBlockedBy(sender.getCurrentUser().id()),
                    "Unblock did not reach both sides");
            restoreFriendship(sender, restarted, peerId);
            require(direct.equals(id("retained chat", done -> sender.openConversation(peerId, done)))
                    && sameMessage(sender, restarted, direct, "Координаты?"), "Block changed the direct id or history");
            restarted.selectConversation(direct);
            success("remove friend", done -> sender.removeFriend(peerId, done));
            until(() -> sender.getFriends().isEmpty() && restarted.getFriends().isEmpty()
                    && sender.getConversations().isEmpty() && restarted.getConversations().isEmpty()
                    && sender.getMessages(direct).isEmpty() && restarted.getMessages(direct).isEmpty()
                    && restarted.getSelectedConversation() == null,
                    "Friend or direct conversation still available after removal");
            require(sameMessage(sender, restarted, group, "Собрались"), "Direct removal also erased group chat");
            restoreFriendship(sender, restarted, peerId);
            String fresh = id("fresh direct", done -> sender.openConversation(peerId, done));
            require(!fresh.equals(direct) && sender.getMessages(fresh).isEmpty(), "Re-adding restored stale history");
            waitForLimit(pointSent, 5);
            success("send after re-adding", done -> sender.send(fresh, "Новая переписка", done));
            until(() -> sameMessage(sender, restarted, fresh, "Новая переписка") && restarted.getDirectUnread() == 1,
                    "Fresh direct did not receive its first message");
            success("delete group", done -> sender.deleteGroup(group, done));
            until(() -> sender.getGroup(group) == null && restarted.getGroup(group) == null
                    && sender.getMessages(group).isEmpty() && restarted.getMessages(group).isEmpty(),
                    "Group history not removed after deletion");
        } finally {
            restarted.stop();
        }
    }

    private static void restoreFriendship(MessengerService sender, MessengerService peer, String peerId) throws Exception {
        success("friend request after reconnect", done -> sender.sendFriendRequest(peerId, done));
        until(() -> peer.getRequests().size() == 1, "Missing new request");
        peer.acceptFriendRequest(peer.getRequests().getFirst().id());
        until(() -> sender.isFriend(peerId) && peer.isFriend(sender.getCurrentUser().id())
                && peer.getRequests().isEmpty(), "Friendship not restored");
    }

    private static boolean sameMessage(MessengerService sender, MessengerService peer, String chat, String text) {
        List<Message> rows = sender.getMessages(chat);
        return rows.size() == 1 && text.equals(rows.getFirst().text()) && rows.equals(peer.getMessages(chat));
    }

    private static long verifyPoint(MessengerService sender, MessengerService peer, String direct) throws Exception {
        JsonObject card = new JsonObject();
        card.addProperty("type", "waypoint");
        card.addProperty("serverKey", "a".repeat(64));
        card.addProperty("dimension", "minecraft:overworld");
        card.addProperty("x", 4);
        card.addProperty("y", 65);
        card.addProperty("z", -7);
        success("point", done -> sender.sendWithAttachment(direct, "Точка", card, done));
        long pointSent = System.nanoTime();
        until(() -> peer.sharedPoints().size() == 1 && sender.sharedPoints().equals(peer.sharedPoints()), "Missing point");
        long pointId = sender.sharedPoints().getFirst().message().id();
        JsonObject updated = card.deepCopy();
        updated.addProperty("x", 11);
        success("edit point", done -> sender.editPoint(direct, pointId, "Изменено", updated, done));
        long editedAt = System.nanoTime();
        until(() -> peer.sharedPoints().getFirst().message().attachment().x() == 11
                && sender.sharedPoints().equals(peer.sharedPoints()), "Point edit missing");
        waitForLimit(editedAt, 3);
        success("delete point", done -> sender.deletePoint(direct, pointId, done));
        until(() -> peer.sharedPoints().isEmpty() && sender.sharedPoints().isEmpty()
                && sameMessage(sender, peer, direct, "Координаты?"), "Deleted point returned");
        return pointSent;
    }

    // Keep the server's real sender and point limits active. Count time already spent checking SSE.
    private static void waitForLimit(long accepted, int seconds) throws InterruptedException {
        long interval = TimeUnit.SECONDS.toNanos(seconds) + TimeUnit.MILLISECONDS.toNanos(50);
        TimeUnit.NANOSECONDS.sleep(interval - (System.nanoTime() - accepted));
    }

    private static void success(String action, Consumer<Consumer<Boolean>> start) throws Exception {
        var result = new CompletableFuture<Boolean>();
        start.accept(result::complete);
        require(Boolean.TRUE.equals(result.get(5, TimeUnit.SECONDS)), action + " failed");
    }

    private static String id(String action, Consumer<Consumer<String>> start) throws Exception {
        var result = new CompletableFuture<String>();
        start.accept(result::complete);
        String value = result.get(5, TimeUnit.SECONDS);
        require(value != null && !value.isBlank(), action + " returned no id");
        return value;
    }
}
