package com.hnp.backendofflinefirst.service.alarm;

import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.Arrays;
import java.util.HexFormat;

/**
 * One signed JSON POST to a receiver registered in the panel (V21). Taken out of the alarm
 * dispatcher on 2026-12-13 so that the rules below are written once: a maintenance need's request
 * to another system (V71, {@code NeedActionDelivery}) sends through this same class, adding the
 * target's credential and fixed headers.
 *
 * <ul>
 *   <li>The target is checked by {@link AlarmWebhookTargetPolicy} before every request, on what
 *       the host resolves to at that moment.</li>
 *   <li>Redirects are never followed; connect and request timeouts are mandatory.</li>
 *   <li>{@code X-Webhook-Signature} is HMAC-SHA256 over {@code timestamp + "." + body}, computed per
 *       attempt over the exact bytes sent.</li>
 *   <li>The answer is read only up to a bound. A caller that keeps nothing (the alarm webhook)
 *       asks for zero bytes; one that reads an answer (§66's request would read {@code externalId})
 *       gets at most what it asked for, and is told when the answer was longer — it must then
 *       ignore it rather than parse a prefix.</li>
 *   <li>The key and the secret are never logged and never put into an error.</li>
 * </ul>
 *
 * <p>Never called inside a transaction: the callers claim and lease their row in one, post with
 * none open, and record the outcome in another.
 */
@Component
public class SignedWebhookPost {

    /** Read (and discarded) beyond what the caller keeps, so the connection can be reused. */
    static final int MAX_DRAINED_BODY = 8 * 1024;
    private static final int MAX_ERROR = 1000;

    private final AlarmSettings settings;
    private final AlarmWebhookTargetPolicy targetPolicy;
    private volatile HttpClient client;

    public SignedWebhookPost(AlarmSettings settings, AlarmWebhookTargetPolicy targetPolicy) {
        this.settings = settings;
        this.targetPolicy = targetPolicy;
    }

    /**
     * What to send. {@code apiKey} may be null; {@code signingSecret} may not. {@code extraHeaders}
     * — a target system's credential and fixed headers (V71) — are checked by the caller
     * ({@code OutboundCredentialPolicy}) and never override one this class sets.
     */
    public record Request(String url, String eventId, String eventType, byte[] body,
                          String signingSecret, String apiKey, String userAgent,
                          java.util.List<java.util.Map.Entry<String, String>> extraHeaders) {

        public Request(String url, String eventId, String eventType, byte[] body,
                       String signingSecret, String apiKey, String userAgent) {
            this(url, eventId, eventType, body, signingSecret, apiKey, userAgent, java.util.List.of());
        }
    }

    /**
     * What came back. {@code delivered} is any 2xx. {@code body} holds at most the bytes asked for
     * and is empty when none were; {@code bodyTooLong} says the answer did not fit and {@code body}
     * is then empty too. {@code error} is ours — the status line or the exception — never the
     * receiver's text.
     */
    public record Response(boolean delivered, Integer statusCode, String error, byte[] body, boolean bodyTooLong,
                           java.net.http.HttpHeaders headers) {

        static Response failed(Integer statusCode, String error) {
            return new Response(false, statusCode, error, new byte[0], false, null);
        }

        /** A response header's first value, or null — e.g. {@code Location} for a created work order. */
        public String header(String name) {
            return headers == null ? null : headers.firstValue(name).orElse(null);
        }
    }

    public Response send(Request request, int keepBodyBytes) {
        try {
            URI target = URI.create(request.url());
            String refused = targetPolicy.problemWith(target);
            if (refused != null) {
                return Response.failed(null, refused);
            }
            String timestamp = Long.toString(System.currentTimeMillis() / 1000L);
            HttpRequest.Builder builder = HttpRequest.newBuilder(target)
                    .timeout(Duration.ofMillis(settings.getRequestTimeoutMs()))
                    .header("Content-Type", "application/json; charset=utf-8")
                    .header("X-Event-Id", request.eventId())
                    .header("X-Event-Type", request.eventType())
                    .header("X-Webhook-Timestamp", timestamp)
                    .header("X-Webhook-Signature", "sha256=" + signature(request.signingSecret(), timestamp, request.body()))
                    .header("User-Agent", request.userAgent())
                    .POST(HttpRequest.BodyPublishers.ofByteArray(request.body()));
            if (request.apiKey() != null && !request.apiKey().isBlank()) {
                builder.header("X-API-Key", request.apiKey());
            }
            for (java.util.Map.Entry<String, String> header : request.extraHeaders()) {
                builder.header(header.getKey(), header.getValue());
            }
            HttpResponse<InputStream> response = httpClient().send(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
            int status = response.statusCode();
            int keep = Math.max(0, keepBodyBytes);
            byte[] read = readBounded(response.body(), Math.max(keep + 1, MAX_DRAINED_BODY));
            boolean tooLong = keep > 0 && read.length > keep;
            byte[] kept = keep == 0 || tooLong ? new byte[0] : read;
            if (status >= 200 && status < 300) {
                return new Response(true, status, null, kept, tooLong, response.headers());
            }
            // The status code only: the body is somebody else's answer to a request whose address
            // was typed in a page, and the delivery log is readable in that page.
            return new Response(false, status, "HTTP " + status, kept, tooLong, response.headers());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Response.failed(null, "Interrupted");
        } catch (IOException | RuntimeException e) {
            return Response.failed(null, trim(e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : ": " + e.getMessage())));
        }
    }

    private HttpClient httpClient() {
        HttpClient current = client;
        if (current == null) {
            synchronized (this) {
                current = client;
                if (current == null) {
                    current = HttpClient.newBuilder()
                            .connectTimeout(Duration.ofMillis(settings.getConnectTimeoutMs()))
                            .followRedirects(HttpClient.Redirect.NEVER)
                            .version(HttpClient.Version.HTTP_1_1)
                            .build();
                    client = current;
                }
            }
        }
        return current;
    }

    private static byte[] readBounded(InputStream body, int max) throws IOException {
        if (body == null) {
            return new byte[0];
        }
        try (InputStream in = body) {
            byte[] read = in.readNBytes(max);
            return read.length == max ? read : Arrays.copyOf(read, read.length);
        }
    }

    /**
     * Hex HMAC-SHA256 of {@code timestamp + "." + body} under {@code secret} — what a receiver
     * recomputes to check {@code X-Webhook-Signature}.
     */
    public static String signature(String secret, String timestamp, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update(timestamp.getBytes(StandardCharsets.UTF_8));
            mac.update((byte) '.');
            mac.update(body);
            return HexFormat.of().formatHex(mac.doFinal());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 is unavailable", e);
        }
    }

    static String trim(String text) {
        if (text == null) {
            return null;
        }
        return text.length() <= MAX_ERROR ? text : text.substring(0, MAX_ERROR);
    }
}
