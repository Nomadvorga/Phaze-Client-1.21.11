package vorga.phazeclient.base.util;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vorga.phazeclient.implement.messenger.MessengerSession;
import vorga.phazeclient.implement.messenger.MessengerSession.HttpResult;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.util.concurrent.TimeUnit;

/** Adapter for the package-private shared transport. Only GET requests can be retried here. */
final class MessengerHttp implements MessengerSession.Transport {
    private static final Logger LOG = LoggerFactory.getLogger("PhazeMessenger");

    @Override
    public HttpResult send(String method, String path, String body, String token,
                           int timeoutMs, HttpClient.Version freshProtocol) {
        long startedAt = System.nanoTime();
        try {
            String base = RemoteRulesService.getInstance().getApiBase();
            var request = PhazeHttpTransport.request(URI.create(base + path), method, body, timeoutMs);
            if (token != null) request.header("Authorization", "Bearer " + token);
            HttpResponse<byte[]> response = "GET".equals(method)
                    ? PhazeHttpTransport.sendRetrying(request.build())
                    : freshProtocol != null
                    ? PhazeHttpTransport.sendFresh(request.build(), freshProtocol)
                    : PhazeHttpTransport.send(request.build());
            return new HttpResult(response.statusCode(), PhazeHttpTransport.body(response));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return new HttpResult(599, "{}");
        } catch (IOException | RuntimeException throwable) {
            LOG.warn("Messenger {} {} failed after {} ms: {}", method, path,
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt), throwable.toString());
            LOG.debug("Messenger request failed: {} {}", method, path, throwable);
            return new HttpResult(599, "{}");
        }
    }

    @Override
    public HttpResponse<InputStream> openStream(String token) throws IOException, InterruptedException {
        var request = PhazeHttpTransport.request(
                URI.create(RemoteRulesService.getInstance().getApiBase() + "/api/chat/events"),
                "GET", null, 40_000
        ).header("Authorization", "Bearer " + token)
                .setHeader("Accept", "text/event-stream")
                .header("Cache-Control", "no-cache")
                .build();
        return PhazeHttpTransport.sendStream(request);
    }
}
