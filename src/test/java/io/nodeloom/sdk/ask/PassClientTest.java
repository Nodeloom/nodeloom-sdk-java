package io.nodeloom.sdk.ask;

import com.sun.net.httpserver.HttpServer;
import io.nodeloom.sdk.api.ApiException;
import io.nodeloom.sdk.event.JsonReader;
import io.nodeloom.sdk.transport.BoundedBody;
import io.nodeloom.sdk.transport.ResponseTooLargeException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

class PassClientTest {

    private static final String ID = "0b9f0c5e-0000-4000-8000-000000000001";

    private final Queue<Object[]> replies = new ArrayDeque<>();
    private final List<String> asked = new ArrayList<>();
    private final List<Map<String, Object>> bodies = new ArrayList<>();
    private final List<Long> pauses = new ArrayList<>();
    private HttpServer server;
    private PassClient client;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            asked.add(exchange.getRequestMethod() + " " + exchange.getRequestURI() + " " + exchange.getRequestHeaders().getFirst("Authorization"));
            if (!body.isEmpty()) {
                bodies.add(JsonReader.parseObject(body));
            }
            Object[] reply = replies.remove();
            byte[] bytes = ((String) reply[1]).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Location", "/elsewhere");
            exchange.sendResponseHeaders((int) reply[0], bytes.length == 0 ? -1 : bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        client = new PassClient("nlp_test", "http://127.0.0.1:" + server.getAddress().getPort() + "/", pauses::add);
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private void said(String status) {
        replies.add(new Object[]{200, "{\"id\":\"" + ID + "\",\"status\":\"" + status + "\",\"message\":\"m\",\"comment\":\"Fine\"}"});
    }

    @Test
    void waitsForThePersonAndSaysYes() throws Exception {
        said("waiting");
        said("waiting");
        said("approved");
        Answer answer = client.ask("send_payment", Map.of("amount", 4200, "to", Map.of("name", "ACME \"Inc\"")));
        assertTrue(answer.isApproved());
        assertEquals("Fine", answer.getComment());
        assertEquals("POST /gw/ask Bearer nlp_test", asked.get(0));
        assertEquals("GET /gw/ask/" + ID + "?wait=45 Bearer nlp_test", asked.get(1));
        assertEquals("send_payment", bodies.get(0).get("action"));
        assertEquals("ACME \"Inc\"", ((Map<?, ?>) ((Map<?, ?>) bodies.get(0).get("details")).get("to")).get("name"));
        assertEquals(36, String.valueOf(bodies.get(0).get("key")).length());
    }

    @ParameterizedTest
    @ValueSource(strings = {"refused", "expired"})
    void takesNothingElseForAYes(String status) throws Exception {
        said(status);
        assertFalse(client.ask("send_payment", null).isApproved());
    }

    @Test
    void stopsWaitingAfterTheTimeout() throws Exception {
        said("waiting");
        Answer answer = client.ask("send_payment", Map.of(), null, Duration.ZERO);
        assertEquals(Answer.Status.WAITING, answer.getStatus());
        assertFalse(answer.isApproved());
        assertEquals(1, asked.size());
    }

    @Test
    void asksAgainWithTheSameKeyAfterAProblem() throws Exception {
        replies.add(new Object[]{503, "{}"});
        replies.add(new Object[]{429, "{}"});
        said("approved");
        said("approved");
        client.ask("send_payment", Map.of());
        client.ask("send_payment", Map.of());
        assertEquals(bodies.get(0).get("key"), bodies.get(2).get("key"));
        assertNotEquals(bodies.get(2).get("key"), bodies.get(3).get("key"));
        assertEquals(List.of(1_000L, 2_000L), pauses);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"403|{\"error\":{\"message\":\"This pass was stopped.\"}}", "200|{\"status\":\"sure\"}", "200|<html>", "200|{\"status\":\"waiting\"}", "302|{}"})
    void throwsWithoutAClearAnswer(int status, String body) {
        replies.add(new Object[]{status, body});
        ApiException problem = assertThrows(ApiException.class, () -> client.ask("send_payment", Map.of()));
        assertEquals(status, problem.getStatusCode());
        assertEquals(1, asked.size());
    }

    @Test
    void throwsWhenNodeLoomCannotBeReached() {
        PassClient lost = new PassClient("nlp_test", "http://127.0.0.1:1", pauses::add);
        assertThrows(IOException.class, () -> lost.ask("send_payment", Map.of()));
        assertEquals(3, pauses.size());
    }

    @Test
    void needsAPass() {
        assertTrue(assertThrows(IllegalArgumentException.class, () -> new PassClient(null, null)).getMessage().contains("NODELOOM_PASS"));
    }

    @Test
    void encodesTheServerSuppliedIdAsOnePathSegment() throws Exception {
        String hostile = "a/../b?wait=0#x y";
        replies.add(new Object[]{200, "{\"id\":\"" + hostile + "\",\"status\":\"waiting\"}"});
        said("approved");
        client.ask("send_payment", Map.of());
        assertEquals("GET /gw/ask/a%2F..%2Fb%3Fwait%3D0%23x%20y?wait=45 Bearer nlp_test", asked.get(1));
    }

    @ParameterizedTest
    @CsvSource({"., %2E", ".., %2E%2E", "ok-1_2, ok-1_2", "a+b, a%2Bb"})
    void pathSegmentEscapesEverythingThatCouldChangeThePath(String id, String expected) {
        assertEquals(expected, PassClient.pathSegment(id));
    }

    @Test
    void refusesAnOversizedAnswerWithoutAskingAgain() {
        String huge = "{\"status\":\"approved\",\"message\":\"" + "x".repeat(BoundedBody.DEFAULT_LIMIT_BYTES) + "\"}";
        replies.add(new Object[]{200, huge});
        assertThrows(ResponseTooLargeException.class, () -> client.ask("send_payment", Map.of()));
        assertEquals(1, asked.size());
        assertTrue(pauses.isEmpty());
    }

    @Test
    void warnsWhenThePassWouldTravelWithoutHttps() {
        List<String> warnings = new ArrayList<>();
        Logger log = Logger.getLogger(PassClient.class.getName());
        Handler handler = new Handler() {
            @Override public void publish(LogRecord record) { warnings.add(record.getMessage()); }
            @Override public void flush() { }
            @Override public void close() { }
        };
        log.addHandler(handler);
        try {
            new PassClient("nlp_secret_value", "http://localhost.example.com:8080/path?x=1");
            new PassClient("nlp_secret_value", "http://127.0.0.1:8080");
            new PassClient("nlp_secret_value", "http://[::1]:8080");
            new PassClient("nlp_secret_value", "http://app.localhost");
            new PassClient("nlp_secret_value", "https://nodeloom.example.com");
            new PassClient("nlp_secret_value", null);
        } finally {
            log.removeHandler(handler);
        }
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).contains("http://localhost.example.com:8080"));
        assertFalse(warnings.get(0).contains("nlp_secret_value"));
        assertFalse(warnings.get(0).contains("x=1"));
    }
}
