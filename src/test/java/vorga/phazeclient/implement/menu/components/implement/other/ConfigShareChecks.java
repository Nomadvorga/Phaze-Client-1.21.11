package vorga.phazeclient.implement.menu.components.implement.other;

import vorga.phazeclient.base.util.Lang;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

public final class ConfigShareChecks {
    private static int checks;

    private ConfigShareChecks() {}

    public static void main(String[] args) throws Exception {
        check(ConfigShareModalComponent.parseMaxUses("") == null, "empty means no requested limit");
        check(ConfigShareModalComponent.parseMaxUses("2147483647") == Integer.MAX_VALUE, "largest legal limit");
        for (String bad : List.of("2147483648", "999999999999999", "-1", "0", "oops")) {
            try {
                ConfigShareModalComponent.parseMaxUses(bad);
                throw new AssertionError("accepted limit " + bad);
            } catch (NumberFormatException expected) {
                // Only the empty field may produce a null limit.
            }
        }
        for (String bad : List.of("null", "[]", "{}", "42", "true", "\"\"", "\" \"")) {
            check(ConfigShareApi.parseUpload(201, "{\"id\":" + bad + "}").error() != null, "invalid id " + bad);
            check(ConfigShareApi.parseDownload(200, "{\"payload\":" + bad + "}").error() != null, "invalid payload " + bad);
        }
        check(ConfigShareApi.parseUpload(201, "{\"id\":\"p1-1234-abcd\"}").value().equals("p1-1234-abcd"), "valid id");
        check(ConfigShareApi.parseDownload(200, "{\"payload\":\"PHAZE1:data\",\"name\":null}").value().name() == null,
                "optional name");
        check(ConfigShareApi.parseDownload(200, "{\"payload\":\"PHAZE1:data\",\"name\":{}}").error() != null,
                "invalid name");
        check(ConfigShareApi.parseUpload(429, "{\"error\":\"quota_exceeded\",\"limit\":null}").error().key()
                .equals("status.cloud_bad_response"), "invalid quota field");
        check(ConfigShareApi.parseDownload(200, "{").error() != null, "invalid JSON");
        try {
            ConfigShareApi.readBody(new ByteArrayInputStream("я".repeat(262145).getBytes(StandardCharsets.UTF_8)));
            throw new AssertionError("accepted oversized UTF-8 response");
        } catch (IOException expected) {
            // Byte limit, independent of character count.
        }
        verifyRequestIsolation();
        verifyQueueTimeout();
        verifyModalLifetime();
        System.out.println("Config sharing checks passed: " + checks);
    }

    private static void verifyRequestIsolation() throws Exception {
        CountDownLatch ready = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        String previous = Lang.getActive();
        try {
            Lang.setActive(Lang.EN);
            var upload = ConfigShareApi.submit(() -> {
                ready.countDown();
                try {
                    if (!finish.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("timeout");
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                }
                return ConfigShareApi.parseUpload(429, "{\"error\":\"quota_exceeded\",\"limit\":7}");
            });
            check(ready.await(5, TimeUnit.SECONDS), "first request started");
            var download = ConfigShareApi.submit(() -> ConfigShareApi.parseDownload(410, "")).get(5, TimeUnit.SECONDS);
            finish.countDown();
            var quota = upload.get(5, TimeUnit.SECONDS).error();
            Lang.setActive(Lang.RU);
            check(quota.localized().equals(Lang.t("status.cloud_quota_exceeded").replace("%d", "7")), "localize on display");
            check(download.error().key().equals("status.cloud_exhausted"), "request owns its error");
        } finally {
            finish.countDown();
            Lang.setActive(previous);
        }
    }

    private static void verifyQueueTimeout() throws Exception {
        var running = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        var sent = new AtomicBoolean();
        Supplier<ConfigShareApi.Result<String>> upload = () -> {
            running.countDown();
            try {
                if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("timeout");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
            }
            return new ConfigShareApi.Result<>("ok", null);
        };
        var first = ConfigShareApi.submit(upload, 500);
        var second = ConfigShareApi.submit(upload, 500);
        try {
            check(running.await(5, TimeUnit.SECONDS), "all workers occupied");
            var waiting = ConfigShareApi.submit(() -> {
                sent.set(true);
                return new ConfigShareApi.Result<>("late post", null);
            }, 550);
            check(waiting.get(3, TimeUnit.SECONDS).error().key().equals("status.cloud_rate_limited"),
                    "expired queue entry returns a local load error");
            check(!first.isDone() && !second.isDone(), "queue timeout cannot discard in-flight uploads");
        } finally {
            release.countDown();
        }
        check(first.get(5, TimeUnit.SECONDS).value().equals("ok") && second.get(5, TimeUnit.SECONDS).value().equals("ok"),
                "both active uploads return their real responses");
        ConfigShareApi.submit(upload).get(5, TimeUnit.SECONDS);
        check(!sent.get(), "expired POST never runs after a worker becomes available");
    }

    private static void verifyModalLifetime() throws Exception {
        ConfigShareModalComponent modal = new ConfigShareModalComponent(Runnable::run);
        Field open = field("open");
        Field waiting = field("pending");
        Field error = field("statusError");
        open.setBoolean(modal, true);
        waiting.setBoolean(modal, true);
        CompletableFuture<ConfigShareApi.Result<String>> old = new CompletableFuture<>();
        modal.awaitCloud(old, ignored -> { throw new AssertionError("closed modal received late success"); });
        modal.close();
        open.setBoolean(modal, true);
        waiting.setBoolean(modal, true);
        old.complete(new ConfigShareApi.Result<>("id", null));
        check(waiting.getBoolean(modal) && !error.getBoolean(modal), "old request cannot finish new action");
        modal.awaitCloud(CompletableFuture.failedFuture(new IOException()), ignored -> { throw new AssertionError(); });
        check(!waiting.getBoolean(modal) && error.getBoolean(modal), "exception clears loading");
        waiting.setBoolean(modal, true);
        modal.awaitCloud(CompletableFuture.completedFuture(ConfigShareApi.parseUpload(201, "{}")), ignored -> {
            throw new AssertionError();
        });
        check(!waiting.getBoolean(modal) && error.getBoolean(modal), "malformed response clears loading");
        field("inputText").set(modal, "2147483648");
        modal.keyPressed(org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER, 0, 0);
        check(field("statusMessage").get(modal).equals(Lang.t("status.invalid_max_uses")) && !waiting.getBoolean(modal),
                "overflow rejected before export or network access");
    }

    private static Field field(String name) throws Exception {
        Field field = ConfigShareModalComponent.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static void check(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
        checks++;
    }
}
