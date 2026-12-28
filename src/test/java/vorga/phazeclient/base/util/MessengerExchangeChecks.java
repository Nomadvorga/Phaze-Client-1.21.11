package vorga.phazeclient.base.util;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import vorga.phazeclient.implement.messenger.model.NoticeKind;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static vorga.phazeclient.base.util.MessengerLoopback.*;

/** Two independent clients. The scripted server relays their actual POST payloads in controlled order. */
public final class MessengerExchangeChecks {
    public static void main(String[] args) throws Exception {
        try (Server server = new Server()) {
            MessengerService local = server.service(5_000, FAST);
            MessengerService buddy = server.buddy();
            BlockingQueue<NoticeKind> localNotices = new LinkedBlockingQueue<>(), buddyNotices = new LinkedBlockingQueue<>();
            BlockingQueue<Boolean> completions = new LinkedBlockingQueue<>();
            local.setNoticeListener(n -> localNotices.add(n.kind()));
            buddy.setNoticeListener(n -> buddyNotices.add(n.kind()));
            try {
                local.start();
                try (Exchange first = server.connect(local)) {
                    buddy.start();
                    try (Exchange second = server.connect(buddy)) {
                        require(local.isFriend("buddy") && buddy.isFriend("local") && server.logins.get() == 2,
                                "the two participants need separate sessions and rosters");
                        // The sender receives its echo and a later edit before the original ACK.
                        String firstText = "@Buddy привет 🧭";
                        local.sendGlobal("  " + firstText + "  ", completions::add);
                        try (Exchange post = server.next("POST /api/chat/global/messages")) {
                            JsonObject row = relay(post, local, 41, firstText);
                            String echo = event("message", row);
                            first.write(echo.repeat(2));
                            second.write(echo.repeat(2));
                            require(buddyNotices.poll(5, TimeUnit.SECONDS) == NoticeKind.MENTION, "missing mention");
                            until(() -> both(local, buddy, 1, firstText), "initial echo not delivered to both users");
                            JsonObject edit = row.deepCopy();
                            edit.addProperty("text", "исправлено");
                            first.write(event("message_update", edit));
                            second.write(event("message_update", edit));
                            until(() -> both(local, buddy, 1, "исправлено"), "edit was not delivered to both users");
                            post.reply(201, ack(row));
                        }
                        require(Boolean.TRUE.equals(completions.poll(5, TimeUnit.SECONDS))
                                && both(local, buddy, 1, "исправлено"), "late ACK replaced the edit");

                        // Reverse the order. The ACK wins and the echoed event cannot insert a duplicate.
                        buddy.sendGlobal("@Local got it", completions::add);
                        JsonObject reply;
                        try (Exchange post = server.next("POST /api/chat/global/messages")) {
                            reply = relay(post, buddy, 42, "@Local got it");
                            post.reply(201, ack(reply));
                        }
                        require(Boolean.TRUE.equals(completions.poll(5, TimeUnit.SECONDS))
                                && buddy.getGlobalMessages().size() == 2, "ACK did not append the reply");
                        first.write(event("message", reply).repeat(2));
                        second.write(event("message", reply).repeat(2));
                        require(localNotices.poll(5, TimeUnit.SECONDS) == NoticeKind.MENTION, "reply mention missing");
                        until(() -> both(local, buddy, 2, "@Local got it"), "reply histories diverged");

                        // Deletion reaches both clients before the HTTP response. Repeat the old echo as well.
                        local.sendGlobal("temporary", completions::add);
                        try (Exchange post = server.next("POST /api/chat/global/messages")) {
                            JsonObject row = relay(post, local, 43, "temporary");
                            String echo = event("message", row);
                            first.write(echo);
                            second.write(echo);
                            until(() -> both(local, buddy, 3, "temporary"), "temporary message missing");
                            String remove = "event: message_delete\ndata: {\"conversationId\":\"" + GLOBAL
                                    + "\",\"messageId\":43}\n\n";
                            first.write(remove + echo);
                            second.write(remove + echo);
                            until(() -> both(local, buddy, 2, "@Local got it"), "deletion did not reach both clients");
                            post.reply(201, ack(row));
                        }
                        require(Boolean.TRUE.equals(completions.poll(5, TimeUnit.SECONDS)), "lost the final ACK");
                        // Ordered terminal events ensure both streams processed the repeated echo.
                        String end = "event: presence\ndata: {\"userId\":\"buddy\",\"online\":false}\n\n";
                        first.write(end);
                        second.write(end.replace("buddy", "local"));
                        until(() -> !local.isUserOnline("buddy") && !buddy.isUserOnline("local"), "presence barrier");
                        require(both(local, buddy, 2, "@Local got it") && completions.isEmpty()
                                && localNotices.isEmpty() && buddyNotices.isEmpty(), "duplicate notice, ACK or deleted row");
                        buddy.stop();
                        second.awaitDisconnect();
                        require(local.isConnected() && buddy.getGlobalMessages().isEmpty()
                                && local.getGlobalMessages().size() == 2, "disconnect crossed the two clients");
                    }
                    stop(local);
                    first.awaitDisconnect();
                }
            } finally {
                local.stop();
                buddy.stop();
            }
            server.verify();
        }
        System.out.println("Messenger exchange passed: 2 clients, 3 sends, duplicate echoes, edit, delete and disconnect");
    }

    private static JsonObject relay(Exchange post, MessengerService sender, int id, String expected) {
        var body = JsonParser.parseString(post.body).getAsJsonObject();
        require(expected.equals(body.get("text").getAsString()) && !body.get("clientMessageId").getAsString().isBlank(),
                "unexpected outgoing message");
        JsonObject row = new JsonObject();
        row.addProperty("id", id);
        row.addProperty("senderId", sender.getCurrentUser().id());
        row.addProperty("senderUsername", sender.getCurrentUser().username());
        row.add("text", body.get("text"));
        row.addProperty("createdAt", id);
        return row;
    }

    private static String event(String name, JsonObject row) {
        return "event: " + name + "\ndata: {\"conversationId\":\"" + GLOBAL + "\",\"message\":" + row + "}\n\n";
    }

    private static String ack(JsonObject row) {
        return "{\"message\":" + row + "}";
    }

    private static boolean both(MessengerService a, MessengerService b, int count, String text) {
        var rows = a.getGlobalMessages();
        return rows.size() == count && rows.getLast().text().equals(text) && rows.equals(b.getGlobalMessages());
    }
}
