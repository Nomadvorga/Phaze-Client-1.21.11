package vorga.phazeclient.base.util;

import vorga.phazeclient.implement.messenger.MessengerSession;
import vorga.phazeclient.implement.messenger.MessengerSession.HttpResult;
import vorga.phazeclient.implement.messenger.ReadReceipts;

import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

public final class MessengerConsistencyChecks {
    private static final String CHAT = "abcdef0123456789abcdef0123456789";
    private static final String INVITE = """
            {"id":4,"groupId":"%s","groupName":"Squad","inviter":{"id":"bob","username":"Bob"}}
            """.formatted(CHAT);
    private static final String GROUP = """
            {"id":"%s","name":"Squad","ownerId":"me","members":[]}
            """.formatted(CHAT);
    private static final HttpResult FAILURE = new HttpResult(503, "{}");
    private static final HttpResult OK = new HttpResult(200, "{}");
    private static final HttpResult SHARING = new HttpResult(200, "{\"privacy\":{\"shareServer\":true}}");

    public static void main(String[] args) throws Exception {
        System.setProperty("phaze.rules.api", "http://127.0.0.1");
        readCoalescing();
        readRecovery();
        privacyWrites();
        groupFailures();
        System.out.println("Messenger consistency checks passed");
    }

    private static void readCoalescing() {
        Queue<Runnable> tasks = new ArrayDeque<>();
        List<Long> sent = new ArrayList<>();
        ReadReceipts receipts = new ReadReceipts(tasks::add, (chat, sequence) -> {
            sent.add(sequence);
            return sent.size() > 1;
        });
        receipts.mark(CHAT, 4L);
        receipts.mark(CHAT, 6L);
        receipts.mark(CHAT, 5L);
        tasks.remove().run();
        require(tasks.isEmpty() && sent.equals(List.of(6L)), "reads coalesce to the latest sequence without a busy retry");
        receipts.retryPending();
        tasks.remove().run();
        receipts.retryPending();
        require(tasks.isEmpty() && sent.equals(List.of(6L, 6L)), "reconnect retries only unconfirmed reads");
        receipts.mark(CHAT, 7L);
        receipts.forget(CHAT);
        tasks.remove().run();
        require(sent.size() == 2, "a removed group discards queued reads");
    }

    private static void readRecovery() throws Exception {
        Api api = new Api();
        MessengerService service = new MessengerService(api);
        try {
            service.selectConversation(CHAT);
            drain(service);
            service.selectConversation(CHAT);
            drain(service);
            service.selectConversation(CHAT);
            drain(service);
            require(api.reads.equals(List.of("{\"sequence\":4}", "{\"sequence\":4}")), "503 retries on reopen, 200 suppresses duplicates");
        } finally {
            service.stop();
        }
    }

    private static void privacyWrites() throws Exception {
        Api api = new Api();
        MessengerService service = new MessengerService(api);
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        try {
            api.privacy.add(() -> SHARING);
            CompletableFuture<Boolean> initial = new CompletableFuture<>();
            service.setShareServer(true, initial::complete);
            require(get(initial) && service.isSharingServer(), "initial server sharing confirmed");
            api.privacy.add(() -> {
                entered.countDown();
                await(release);
                return FAILURE;
            });
            api.privacy.add(() -> FAILURE);
            CompletableFuture<Boolean> first = new CompletableFuture<>(), second = new CompletableFuture<>();
            service.setShareServer(false, first::complete);
            await(entered);
            service.setShareServer(true, second::complete);
            release.countDown();
            require(!get(first) && !get(second) && service.isSharingServer(), "two failed writes restore the confirmed value");
            drain(service);
            require(api.snapshotReads.get() == 1, "only the latest uncertain privacy write reconciles");
            api.privacy.add(() -> OK);
            CompletableFuture<Boolean> malformed = new CompletableFuture<>();
            service.setShareServer(false, malformed::complete);
            require(!get(malformed) && service.isSharingServer(), "empty 200 does not confirm a privacy change");
        } finally {
            release.countDown();
            service.stop();
        }
    }

    private static void groupFailures() throws Exception {
        Api api = new Api();
        MessengerService service = new MessengerService(api);
        AtomicInteger callbacks = new AtomicInteger();
        try {
            service.handleEvent("group_invite", "{\"invite\":" + INVITE + "}");
            CompletableFuture<String> accept = new CompletableFuture<>();
            service.acceptGroupInvite(4L, accept::complete);
            require(get(accept) == null && service.getGroupInvites().size() == 1, "a failed accept preserves the invitation");
            CompletableFuture<Boolean> decline = new CompletableFuture<>();
            service.declineGroupInvite(4L, decline::complete);
            require(!get(decline) && service.getGroupInvites().size() == 1, "a lost decline response keeps a retryable invite");
            CompletableFuture<String> create = new CompletableFuture<>();
            service.createGroup("Squad", List.of(), id -> {
                callbacks.incrementAndGet();
                create.complete(id);
            });
            require(get(create) == null, "invalid group data completes the form with an error");
            drain(service);
            require(callbacks.get() == 1 && api.creates.get() == 1 && api.groupReads.get() == 3,
                    "ambiguous operations reconcile without a second POST or duplicate callback");
        } finally {
            service.stop();
        }
        service.createGroup("Squad", List.of(), id -> callbacks.incrementAndGet());
        require(callbacks.get() == 2, "a rejected group operation completes synchronously");
    }

    // Two barriers also drain a receipt queued by the initial asynchronous history load.
    private static void drain(MessengerService service) throws Exception {
        for (int i = 0; i < 2; i++) {
            CompletableFuture<Boolean> barrier = new CompletableFuture<>();
            service.sendGlobal("barrier", barrier::complete);
            get(barrier);
        }
    }

    private static final class Api implements MessengerSession.Transport {
        final Queue<Supplier<HttpResult>> privacy = new ConcurrentLinkedQueue<>();
        final List<String> reads = new ArrayList<>();
        final AtomicInteger creates = new AtomicInteger(), groupReads = new AtomicInteger(), snapshotReads = new AtomicInteger();

        @Override public HttpResult send(String method, String path, String body, String token, int timeoutMs, HttpClient.Version version) {
            if (path.endsWith("/read")) {
                reads.add(body);
                return reads.size() == 1 ? FAILURE : OK;
            }
            if (path.contains("/messages?limit=")) return new HttpResult(200, """
                    {"messages":[{"id":4,"sequence":4,"senderId":"bob","senderUsername":"Bob","text":"test","createdAt":4}]}
                    """);
            return switch (method + " " + path) {
                case "POST /api/chat/challenge" -> new HttpResult(404, "{}");
                case "POST /api/chat/session" -> new HttpResult(201, """
                        {"token":"t","user":{"id":"me","username":"Me"}}
                        """);
                case "POST /api/chat/global/messages" -> new HttpResult(422, "{}");
                case "POST /api/chat/me/privacy" -> privacy.remove().get();
                case "GET /api/chat/bootstrap?history=none" -> {
                    snapshotReads.incrementAndGet();
                    yield SHARING;
                }
                case "GET /api/chat/groups" -> {
                    groupReads.incrementAndGet();
                    yield new HttpResult(200, "{\"groups\":[" + GROUP + "],\"invites\":[" + INVITE + "]}");
                }
                case "POST /api/chat/groups" -> {
                    creates.incrementAndGet();
                    yield new HttpResult(201, "{\"group\":{}}");
                }
                case "POST /api/chat/groups/invites/accept" -> FAILURE;
                case "POST /api/chat/groups/invites/decline" -> new HttpResult(599, "{}");
                default -> throw new AssertionError(path);
            };
        }

        @Override public HttpResponse<InputStream> openStream(String token) {
            throw new AssertionError("unexpected live connection");
        }
    }

    private static void await(CountDownLatch signal) {
        try {
            require(signal.await(10, TimeUnit.SECONDS), "timed out waiting for test response");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
    }

    private static <T> T get(CompletableFuture<T> result) throws Exception {
        return result.get(10, TimeUnit.SECONDS);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
