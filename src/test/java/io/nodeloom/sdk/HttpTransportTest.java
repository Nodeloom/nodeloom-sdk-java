package io.nodeloom.sdk;

import com.sun.net.httpserver.HttpServer;
import io.nodeloom.sdk.control.ControlRegistry;
import io.nodeloom.sdk.event.BatchRequest;
import io.nodeloom.sdk.event.BatchResponse;
import io.nodeloom.sdk.event.TelemetryEvent;
import io.nodeloom.sdk.transport.BoundedBody;
import io.nodeloom.sdk.transport.HttpTransport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class HttpTransportTest {

    private static final String HALTED =
            "{\"control\":{\"agent_name\":\"a\",\"halted\":true,\"halt_reason\":\"r\",\"halt_source\":\"agent\",\"revision\":7}";

    private HttpServer server;
    private volatile String reply;
    private ControlRegistry registry;
    private HttpTransport transport;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            byte[] bytes = reply.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        registry = new ControlRegistry();
        NodeLoomConfig config = new NodeLoomConfig("sdk_test", "http://127.0.0.1:" + server.getAddress().getPort(),
                "test", null, 1000, 10, 5000, 3, 10, 10000);
        transport = new HttpTransport(config, registry);
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private BatchResponse send() throws Exception {
        return transport.send(new BatchRequest(List.of(new TelemetryEvent().put("type", "trace_start"))));
    }

    @Test
    void appliesThePiggyBackedControlPayload() throws Exception {
        reply = HALTED + "}";
        BatchResponse response = send();
        assertEquals(200, response.getStatusCode());
        assertTrue(registry.isHalted("a"));
    }

    @Test
    void oversizedResponseIsNotBufferedOrParsed() throws Exception {
        reply = HALTED + ",\"pad\":\"" + "x".repeat(BoundedBody.DEFAULT_LIMIT_BYTES) + "\"}";
        BatchResponse response = send();
        assertEquals(200, response.getStatusCode());
        assertEquals("[response body too large]", response.getBody());
        assertFalse(registry.isHalted("a"));
    }

    @Test
    void deeplyNestedResponseDoesNotEscapeAsStackOverflow() throws Exception {
        reply = "{\"control\":" + "[".repeat(50_000) + "]".repeat(50_000) + "}";
        BatchResponse response = send();
        assertEquals(200, response.getStatusCode());
        assertFalse(registry.isHalted("a"));
    }
}
