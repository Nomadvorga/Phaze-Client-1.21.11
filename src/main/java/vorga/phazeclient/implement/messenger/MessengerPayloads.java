package vorga.phazeclient.implement.messenger;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import vorga.phazeclient.implement.messenger.model.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Decode the same wire format for HTTP snapshots, acknowledgements and stream events. */
public final class MessengerPayloads {
    private MessengerPayloads() {}

    public static void readFriends(JsonObject root, ChatRoster.Refresh snapshot) {
        List<Friend> next = new ArrayList<>();
        Map<String, ChatRoster.Presence> players = new HashMap<>();
        for (JsonElement element : root.getAsJsonArray("friends")) {
            JsonObject row = element.getAsJsonObject();
            Friend friend = friendOf(row);
            next.add(friend);
            players.put(friend.id(), new ChatRoster.Presence(onlineOf(row), serverOf(row)));
        }
        snapshot.friends(next);
        snapshot.presence(players);
    }

    private static List<FriendRequest> pendingRequests(JsonArray rows) {
        List<FriendRequest> next = new ArrayList<>();
        for (JsonElement element : rows) {
            FriendRequest request = requestOf(element.getAsJsonObject());
            if (request != null) next.add(request);
        }
        return next;
    }

    public static void readRequests(JsonObject root, ChatRoster.Refresh snapshot) {
        snapshot.requests(pendingRequests(root.getAsJsonArray("requests")),
                root.has("outgoing") ? pendingRequests(root.getAsJsonArray("outgoing")) : null);
    }

    public static void readBlocked(JsonObject root, ChatRoster.Refresh snapshot) {
        List<Friend> next = new ArrayList<>();
        for (JsonElement element : root.getAsJsonArray("blocked")) next.add(friendOf(element.getAsJsonObject()));
        snapshot.blocked(next);
    }

    private static long lastMessageId(JsonObject row) {
        JsonElement last = row.get("lastMessage");
        if (last == null || !last.isJsonObject()) return 0L;
        JsonElement id = last.getAsJsonObject().get("id");
        return id == null || id.isJsonNull() ? 0L : id.getAsLong();
    }

    public static List<Conversation> readConversations(JsonObject root, ChatRoster.Refresh snapshot) {
        List<Conversation> next = new ArrayList<>();
        for (JsonElement element : root.getAsJsonArray("conversations")) {
            JsonObject row = element.getAsJsonObject();
            Conversation chat = conversationOf(row);
            next.add(chat);
            snapshot.lastMessageId(chat.id(), lastMessageId(row));
        }
        snapshot.conversations(next);
        return next;
    }

    public static List<Group> readGroups(JsonArray rows, JsonArray invites, ChatRoster.Refresh snapshot, ChatUser self) {
        List<Group> next = new ArrayList<>();
        Map<String, ChatRoster.MemberPresence> players = new HashMap<>();
        if (rows != null) {
            for (JsonElement element : rows) {
                JsonObject row = element.getAsJsonObject();
                Group group = groupOf(row, true, players, self);
                next.add(group);
                snapshot.lastMessageId(group.id(), lastMessageId(row));
            }
        }
        List<GroupInvite> nextInvites = new ArrayList<>();
        if (invites != null) {
            for (JsonElement element : invites) nextInvites.add(inviteOf(element.getAsJsonObject()));
        }
        snapshot.members(players);
        snapshot.groups(next, nextInvites);
        return next;
    }

    public static List<Message> messageList(JsonArray array) {
        List<Message> parsed = new ArrayList<>(array.size());
        for (JsonElement element : array) {
            JsonObject message = element.getAsJsonObject();
            JsonElement id = message.get("id");
            // Gson also coerces a one-element array to a number. A cursor must be scalar.
            if (id == null || !id.isJsonPrimitive() || id.getAsBigDecimal().longValueExact() <= 0L) {
                throw new IllegalArgumentException("Invalid messenger history message id");
            }
            parsed.add(messageOf(message));
        }
        return parsed;
    }

    public static Message messageOf(JsonObject message) {
        return new Message(
                message.get("id").getAsLong(),
                message.has("sequence") ? message.get("sequence").getAsLong() : 0L,
                message.get("senderId").getAsString(),
                message.get("senderUsername").isJsonNull() ? "Unknown" : message.get("senderUsername").getAsString(),
                message.get("text").getAsString(),
                attachmentOf(message.get("attachment")),
                message.get("createdAt").getAsLong()
        );
    }

    public static Attachment attachmentOf(JsonElement element) {
        if (element == null || !element.isJsonObject()) return null;
        try {
            JsonObject object = element.getAsJsonObject();
            String type = object.has("type") ? object.get("type").getAsString() : "";
            return switch (type) {
                case "waypoint", "death" -> {
                    String serverKey = object.get("serverKey").getAsString();
                    String dimension = object.get("dimension").getAsString();
                    int x = object.get("x").getAsBigDecimal().intValueExact();
                    int y = object.get("y").getAsBigDecimal().intValueExact();
                    int z = object.get("z").getAsBigDecimal().intValueExact();
                    boolean valid = SERVER_KEY.matcher(serverKey).matches() && DIMENSION.matcher(dimension).matches()
                            && Math.abs((long) x) <= 30_000_000 && Math.abs((long) z) <= 30_000_000
                            && Math.abs((long) y) <= 4_096;
                    if (!valid) yield null;
                    String server = object.has("server") && object.get("server").isJsonPrimitive()
                            ? object.get("server").getAsString() : null;
                    if (server != null && (server.length() > 253 || !HOST.matcher(server).matches()
                            || !serverKey.equals(MessengerWorldKeys.keyOf(server)))) {
                        server = null;
                    }
                    int color = object.has("color") ? object.get("color").getAsInt() : -1;
                    int display = object.has("display") ? object.get("display").getAsInt() : -1;
                    String realm = object.has("realm") && object.get("realm").isJsonPrimitive()
                            ? object.get("realm").getAsString() : null;
                    realm = MessengerWorldKeys.isValidLabel(realm)
                            ? MessengerWorldKeys.normalize(realm) : null;
                    yield new Attachment(type, serverKey, dimension, x, y, z, null, server,
                            color >= 0 && color <= 0xFFFFFF ? color : -1, display >= 0 && display <= 15 ? display : -1, realm);
                }
                case "config" -> {
                    String configId = object.get("configId").getAsString();
                    yield configId.length() <= 32 ? new Attachment(type, null, null, 0, 0, 0, configId, null, -1, -1, null) : null;
                }
                default -> null;
            };
        } catch (RuntimeException malformed) {
            return null;
        }
    }

    private static final java.util.regex.Pattern SERVER_KEY = java.util.regex.Pattern.compile("[0-9a-f]{64}");
    public static final java.util.regex.Pattern HOST =
            java.util.regex.Pattern.compile("[a-z0-9][a-z0-9-]{0,62}(?:\\.[a-z0-9][a-z0-9-]{0,62})*");
    private static final java.util.regex.Pattern DIMENSION =
            java.util.regex.Pattern.compile("[a-z0-9_.-]{1,32}:[a-z0-9_./-]{1,48}");

    public static Friend friendOf(JsonObject row) {
        return new Friend(row.get("id").getAsString(), usernameOf(row),
                row.has("createdAt") ? row.get("createdAt").getAsLong() : 0L);
    }

    public static boolean onlineOf(JsonObject row) {
        return row.has("online") && !row.get("online").isJsonNull() && row.get("online").getAsBoolean();
    }

    public static ServerInfo serverOf(JsonObject row) {
        if (!row.has("server") || !row.get("server").isJsonObject()) return null;
        JsonObject server = row.getAsJsonObject("server");
        if (!server.has("name") || !server.has("address")) return null;
        return new ServerInfo(server.get("name").getAsString(), server.get("address").getAsString());
    }

    private static int intOf(JsonObject row, String field) {
        return row.has(field) && !row.get(field).isJsonNull() ? row.get(field).getAsInt() : 0;
    }

    public static FriendRequest requestOf(JsonObject row) {
        if (!"pending".equals(row.get("status").getAsString())) return null;
        JsonObject requester = row.getAsJsonObject("requester");
        JsonObject target = row.getAsJsonObject("target");
        return new FriendRequest(
                row.get("id").getAsLong(),
                requester.get("id").getAsString(), usernameOf(requester),
                target.get("id").getAsString(), usernameOf(target),
                row.get("status").getAsString(), row.get("createdAt").getAsLong()
        );
    }

    private static String requiredGroupText(JsonObject row, String field, String path) {
        JsonElement value = row.get(field);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()
                || value.getAsString().isBlank()) {
            throw new IllegalStateException("Missing or invalid " + path + "." + field);
        }
        return value.getAsString();
    }

    // Only the chat list owns previews and unread counts. Acknowledgements and live changes update membership.
    public static Group groupOf(JsonElement source, boolean withPreview, Map<String, ChatRoster.MemberPresence> players, ChatUser self) {
        if (source == null || !source.isJsonObject()) throw new IllegalStateException("Missing or invalid group");
        JsonObject row = source.getAsJsonObject();
        String id = requiredGroupText(row, "id", "group");
        String name = requiredGroupText(row, "name", "group");
        String owner = requiredGroupText(row, "ownerId", "group");
        List<GroupMember> members = new ArrayList<>();
        if (row.has("members")) {
            if (!row.get("members").isJsonArray()) throw new IllegalStateException("Invalid group.members");
            for (JsonElement element : row.getAsJsonArray("members")) {
                if (!element.isJsonObject()) throw new IllegalStateException("Invalid group.members[]");
                JsonObject member = element.getAsJsonObject();
                String memberId = requiredGroupText(member, "id", "group.members[]");
                JsonElement role = member.get("role");
                members.add(new GroupMember(memberId, usernameOf(member),
                        role == null || role.isJsonNull() ? "member" : role.getAsString()));
                if (players != null && (self == null || !memberId.equals(self.id())) && (member.has("online") || member.has("server"))) {
                    players.put(memberId, new ChatRoster.MemberPresence(member.has("online") ? onlineOf(member) : null,
                            member.has("server"), serverOf(member)));
                }
            }
        }
        JsonElement lastMessage = withPreview ? row.get("lastMessage") : null;
        JsonObject last = lastMessage != null && lastMessage.isJsonObject() ? lastMessage.getAsJsonObject() : null;
        if (last != null && (!last.has("text") || !last.get("text").isJsonPrimitive()
                || !last.has("createdAt") || !last.get("createdAt").isJsonPrimitive())) {
            throw new IllegalStateException("Missing or invalid group.lastMessage.text or group.lastMessage.createdAt");
        }
        JsonElement sender = last == null ? null : last.get("senderUsername");
        return new Group(id, name, owner, members,
                sender == null || sender.isJsonNull() ? null : sender.getAsString(),
                last == null ? "" : last.get("text").getAsString(),
                last == null ? 0L : last.get("createdAt").getAsLong(), withPreview ? intOf(row, "unreadCount") : 0);
    }

    static Ping pingOf(JsonObject root) {
        String userId = root.get("userId").getAsString();
        boolean admin = ChatUser.isAdmin(userId);
        long lifetime = admin && root.has("durationSec")
                ? Math.max(5, Math.min(600, root.get("durationSec").getAsInt())) * 1_000L : 10_000L;
        String label = admin && root.has("label") && !root.get("label").isJsonNull()
                ? root.get("label").getAsString().replaceAll("[\\p{Cntrl}\u00A7]", "").strip() : null;
        if (label != null && label.codePointCount(0, label.length()) > 48) {
            label = label.substring(0, label.offsetByCodePoints(0, 48));
        }
        return new Ping(userId, usernameOf(root), label,
                root.get("serverKey").getAsString(), root.get("dimension").getAsString(),
                root.get("x").getAsInt(), root.get("y").getAsInt(), root.get("z").getAsInt(),
                System.currentTimeMillis() + lifetime);
    }

    public static GroupInvite inviteOf(JsonObject row) {
        JsonObject inviter = row.getAsJsonObject("inviter");
        return new GroupInvite(row.get("id").getAsLong(), row.get("groupId").getAsString(),
                row.get("groupName").getAsString(), inviter.get("id").getAsString(), usernameOf(inviter));
    }

    private static Conversation conversationOf(JsonObject conversation) {
        JsonObject participant = conversation.getAsJsonObject("participant");
        JsonObject last = conversation.get("lastMessage").isJsonNull()
                ? null : conversation.getAsJsonObject("lastMessage");
        return new Conversation(
                conversation.get("id").getAsString(),
                participant.get("id").getAsString(),
                usernameOf(participant),
                last == null ? "" : last.get("text").getAsString(),
                last == null ? 0L : last.get("createdAt").getAsLong(),
                intOf(conversation, "unreadCount")
        );
    }

    public static String usernameOf(JsonObject object) {
        return object != null && object.has("username") && !object.get("username").isJsonNull()
                ? object.get("username").getAsString() : "Unknown";
    }

    public static String stringField(String body, String field) {
        try {
            JsonObject object = JsonParser.parseString(body).getAsJsonObject();
            return object.has(field) && !object.get(field).isJsonNull() ? object.get(field).getAsString() : null;
        } catch (RuntimeException malformed) {
            return null;
        }
    }
}
