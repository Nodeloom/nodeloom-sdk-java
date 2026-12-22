package io.nodeloom.sdk.ask;

import io.nodeloom.sdk.api.ApiException;
import io.nodeloom.sdk.event.JsonReader;
import io.nodeloom.sdk.event.TelemetryEvent;
import io.nodeloom.sdk.transport.BoundedBody;
import io.nodeloom.sdk.transport.Endpoints;
import io.nodeloom.sdk.transport.ResponseTooLargeException;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Asks before something is done, such as sending a payment, with a pass ({@code nlp_...}).
 * The rules of your team answer at once, or a person is asked in NodeLoom or Slack.
 * Anything other than a clear yes is not a yes: problems throw an exception.
 *
 * <pre>{@code
 * Answer answer = PassClient.fromEnvironment()
 *         .ask("send_payment", Map.of("amount", 4200, "recipient", "ACME"));
 * if (answer.isApproved()) {
 *     sendPayment(4200, "ACME");
 * }
 * }</pre>
 *
 * <p>Safe to share between threads.</p>
 */
public final class PassClient {

    private static final Logger logger = Logger.getLogger(PassClient.class.getName());

    private static final String DEFAULT_ENDPOINT = "https://api.nodeloom.io";
    /** The server holds a question open this long, so an answer arrives at once. */
    private static final int WAIT_SECONDS = 45;
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(75);
    private static final int ASK_ATTEMPTS = 4;
    /** A person may take hours, and the server may restart meanwhile. */
    private static final int FOLLOW_ATTEMPTS = 10;
    private static final long LONGEST_PAUSE_MS = 30_000;

    /** Waits between two tries. */
    interface Pause {
        void millis(long duration) throws InterruptedException;
    }

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private final String token;
    private final String url;
    private final Pause pause;

    /**
     * @param token    a pass from NodeLoom
     * @param endpoint the address of NodeLoom, or null for the hosted one
     */
    public PassClient(String token, String endpoint) {
        this(token, endpoint, Thread::sleep);
    }

    PassClient(String token, String endpoint, Pause pause) {
        if (token == null || token.isEmpty()) {
            throw new IllegalArgumentException("Set NODELOOM_PASS to a pass from NodeLoom, or hand it to PassClient.");
        }
        String address = endpoint == null || endpoint.isEmpty() ? DEFAULT_ENDPOINT : endpoint;
        if (Endpoints.isInsecure(address)) {
            logger.warning("NodeLoom endpoint " + Endpoints.describe(address)
                    + " does not use HTTPS. The pass will be sent in plaintext.");
        }
        while (address.endsWith("/")) {
            address = address.substring(0, address.length() - 1);
        }
        this.token = token;
        this.url = address + "/gw/ask";
        this.pause = pause;
    }

    /** Reads {@code NODELOOM_PASS} and {@code NODELOOM_ENDPOINT}. */
    public static PassClient fromEnvironment() {
        return new PassClient(System.getenv("NODELOOM_PASS"), System.getenv("NODELOOM_ENDPOINT"));
    }

    /** Asks, and waits until somebody decides or the request expires. */
    public Answer ask(String action, Map<String, ?> details) throws ApiException, IOException {
        return ask(action, details, null, null);
    }

    /**
     * Asks whether something may be done, and waits for the answer.
     *
     * @param action  a name like {@code send_payment}; rules for it start with {@code app/}
     * @param details what the person should know, and what policies look at
     * @param key     names this one question, so that asking again with the same key returns to it
     *                instead of asking a second time, for example after a restart; null to make one up
     * @param timeout how long to wait for a person; null to wait until the request expires
     * @throws ApiException the question was not accepted, for example because the pass was stopped
     * @throws IOException  NodeLoom could not be reached, or the thread was interrupted
     */
    public Answer ask(String action, Map<String, ?> details, String key, Duration timeout) throws ApiException, IOException {
        long started = System.nanoTime();
        String body = new TelemetryEvent().put("action", action).put("details", details == null ? Map.of() : details)
                .put("key", key == null || key.isEmpty() ? UUID.randomUUID().toString() : key).toJson();
        Answer answer = send("POST", url, body, ASK_ATTEMPTS);
        while (answer.getStatus() == Answer.Status.WAITING) {
            long wait = WAIT_SECONDS;
            if (timeout != null) {
                Duration left = timeout.minusNanos(System.nanoTime() - started);
                if (left.isNegative() || left.isZero()) {
                    return answer;
                }
                wait = Math.min(WAIT_SECONDS, Math.max(1, left.getSeconds()));
            }
            long asked = System.nanoTime();
            answer = send("GET", url + "/" + pathSegment(answer.getId()) + "?wait=" + wait, null, FOLLOW_ATTEMPTS);
            if (answer.getStatus() == Answer.Status.WAITING && System.nanoTime() - asked < 1_000_000_000L) {
                rest(1_000); // The server did not hold the question open
            }
        }
        return answer;
    }

    private Answer send(String method, String address, String body, int attempts) throws ApiException, IOException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(address)).timeout(REQUEST_TIMEOUT)
                .header("Content-Type", "application/json").header("Authorization", "Bearer " + token)
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
                .build();
        for (int attempt = 1; ; attempt++) {
            try {
                HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
                int status = response.statusCode();
                String text = BoundedBody.read(response.body(), BoundedBody.DEFAULT_LIMIT_BYTES);
                if (status == 200) {
                    return read(text);
                }
                if (attempt == attempts || !(status == 429 || status >= 500)) {
                    throw new ApiException(status, text);
                }
            } catch (InterruptedException e) {
                throw interrupted(e);
            } catch (ResponseTooLargeException e) {
                throw e; // Asking again would only fetch the same oversized body
            } catch (IOException e) {
                if (attempt == attempts) {
                    throw e;
                }
            }
            rest(Math.min(LONGEST_PAUSE_MS, 1_000L << (attempt - 1)));
        }
    }

    private void rest(long millis) throws IOException {
        try {
            pause.millis(millis);
        } catch (InterruptedException e) {
            throw interrupted(e);
        }
    }

    private static IOException interrupted(InterruptedException e) {
        Thread.currentThread().interrupt();
        return new IOException("Interrupted while waiting for an answer", e);
    }

    private static Answer read(String body) throws ApiException {
        try {
            Map<String, Object> found = JsonReader.parseObject(body);
            Answer.Status status = Answer.Status.valueOf(String.valueOf(found.get("status")).toUpperCase(Locale.ROOT));
            String id = text(found.get("id"));
            if (status != Answer.Status.WAITING || id != null) {
                String message = text(found.get("message"));
                return new Answer(status, message == null ? "" : message, text(found.get("comment")), id);
            }
        } catch (RuntimeException e) {
            // Falls through: whatever this is, it is no answer
        }
        throw new ApiException(200, "This is not an answer from NodeLoom. Check NODELOOM_ENDPOINT.");
    }

    /** Encodes a server-supplied id as one path segment, so it cannot change the path or add a query. */
    static String pathSegment(String value) {
        String encoded = URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
        // URLEncoder leaves dots alone; "." and ".." would walk the path.
        if (encoded.equals(".") || encoded.equals("..")) {
            encoded = encoded.replace(".", "%2E");
        }
        return encoded;
    }

    private static String text(Object value) {
        return value instanceof String ? (String) value : null;
    }
}
