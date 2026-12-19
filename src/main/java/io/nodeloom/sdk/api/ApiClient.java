package io.nodeloom.sdk.api;

import io.nodeloom.sdk.control.AgentControlPayload;
import io.nodeloom.sdk.control.ControlRegistry;
import io.nodeloom.sdk.event.JsonReader;
import io.nodeloom.sdk.event.TelemetryEvent;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

/**
 * REST API client for NodeLoom.
 *
 * <p>SDK tokens can read, run guardrail checks and stop things.
 * They cannot change anything else, so an agent that is taken over cannot lift
 * its own limits. Use the NodeLoom app for changes.</p>
 *
 * <p>Usage:</p>
 * <pre>{@code
 * NodeLoom client = NodeLoom.builder().apiKey("sdk_...").build();
 * String passes = client.api().listPasses(teamId);
 * }</pre>
 */
public class ApiClient {

    private final HttpClient httpClient;
    private final String endpoint;
    private final String apiKey;
    private final ControlRegistry controlRegistry;

    public ApiClient(String apiKey, String endpoint) {
        this(apiKey, endpoint, null);
    }

    public ApiClient(String apiKey, String endpoint, ControlRegistry controlRegistry) {
        this.apiKey = apiKey;
        this.endpoint = endpoint.replaceAll("/+$", "");
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(30))
                .build();
        this.controlRegistry = controlRegistry;
    }

    /**
     * Make an authenticated API request.
     *
     * @param method HTTP method (usually GET)
     * @param path   API path with optional query string (e.g., "/api/credentials?teamId=...")
     * @return Response body as a string (JSON)
     * @throws ApiException if the request fails with a non-2xx status code
     * @throws IOException  if a network error occurs
     */
    public String request(String method, String path) throws ApiException, IOException {
        return request(method, path, null);
    }

    /**
     * Make an authenticated API request with a JSON body.
     *
     * @param method HTTP method (usually GET)
     * @param path   API path with optional query string (e.g., "/api/credentials?teamId=...")
     * @param body   Optional JSON request body (pass null for no body)
     * @return Response body as a string (JSON)
     * @throws ApiException if the request fails with a non-2xx status code
     * @throws IOException  if a network error occurs
     */
    public String request(String method, String path, String body) throws ApiException, IOException {
        String url = endpoint + path;

        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + apiKey)
                .timeout(Duration.ofSeconds(30));

        if (body != null && !body.isEmpty()) {
            builder.method(method, HttpRequest.BodyPublishers.ofString(body));
        } else if ("POST".equalsIgnoreCase(method) || "PUT".equalsIgnoreCase(method) || "PATCH".equalsIgnoreCase(method)) {
            builder.method(method, HttpRequest.BodyPublishers.ofString("{}"));
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }

        try {
            HttpResponse<String> response = httpClient.send(
                    builder.build(),
                    HttpResponse.BodyHandlers.ofString()
            );

            int status = response.statusCode();
            String responseBody = response.body();
            if (status < 200 || status >= 300) {
                if (responseBody != null && responseBody.length() > 4096) {
                    responseBody = responseBody.substring(0, 4096) + "...[truncated]";
                }
                throw new ApiException(status, responseBody);
            }

            return responseBody;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Request interrupted", e);
        }
    }

    // -- Convenience Methods --------------------------------------------------

    /** List the agent runs of a team. The runs are in {@code content}. */
    public String listExecutions(String teamId, int page, int size) throws ApiException, IOException {
        return request("GET", "/api/executions/team/" + encode(teamId) + "?page=" + page + "&size=" + size);
    }

    /** Get one agent run with its steps. */
    public String getExecution(String executionId) throws ApiException, IOException {
        return request("GET", "/api/executions/" + encode(executionId));
    }

    /** List the stored keys of a team. The keys themselves are never returned. */
    public String listCredentials(String teamId) throws ApiException, IOException {
        return request("GET", "/api/credentials?teamId=" + encode(teamId));
    }

    /**
     * Run guardrail checks on text content.
     *
     * @param teamId UUID string, or empty/null when calling via an SDK token
     *     (the backend infers the team from the token).
     */
    public String checkGuardrails(String teamId, String requestBodyJson) throws ApiException, IOException {
        String path = (teamId == null || teamId.isEmpty())
                ? "/api/guardrails/check"
                : "/api/guardrails/check?teamId=" + encode(teamId);
        String response = request("POST", path, requestBodyJson);

        // If the registry is wired and the response carries a guardrail session id,
        // cache it so the next trace_start can attach it for HARD-mode enforcement.
        if (controlRegistry != null && response != null) {
            try {
                Map<String, Object> parsed = JsonReader.parseObject(response);
                Object sessionId = parsed.get("guardrailSessionId");
                if (sessionId instanceof String && !((String) sessionId).isEmpty()) {
                    String agentName = extractAgentName(requestBodyJson);
                    if (agentName != null && !agentName.isEmpty()) {
                        AgentControlPayload state = controlRegistry.snapshot(agentName);
                        controlRegistry.recordGuardrailSession(agentName, (String) sessionId,
                                state.getGuardrailSessionTtlSeconds());
                    }
                }
            } catch (RuntimeException ignored) {
                // Best-effort caching; never fail the user's call.
            }
        }
        return response;
    }

    /** Convenience: parse {@code agentName} out of the request body JSON. */
    private static String extractAgentName(String requestBodyJson) {
        if (requestBodyJson == null) return null;
        try {
            Map<String, Object> body = JsonReader.parseObject(requestBodyJson);
            Object name = body.get("agentName");
            return name == null ? null : name.toString();
        } catch (RuntimeException e) {
            return null;
        }
    }

    // -- Costs --

    /**
     * Get the cost summary. Query parameters: {@code agentId}, {@code from} and {@code to},
     * as ISO 8601 times with a time zone, for example {@code 2026-01-01T00:00:00Z}.
     */
    public String getCosts(String queryParams) throws ApiException, IOException {
        String path = "/api/sdk/v1/costs";
        if (queryParams != null && !queryParams.isEmpty()) path += "?" + queryParams;
        return request("GET", path);
    }

    // -- Metrics --

    public String getMetrics(String queryParams) throws ApiException, IOException {
        String path = "/api/sdk/v1/metrics";
        if (queryParams != null && !queryParams.isEmpty()) path += "?" + queryParams;
        return request("GET", path);
    }

    // -- Agent guardrails --

    /** Get guardrail config for an SDK agent (read-only, change it in the NodeLoom app). */
    public String getGuardrailConfig(String agentName) throws ApiException, IOException {
        return request("GET", "/api/sdk/v1/agents/" + encode(agentName) + "/guardrails");
    }

    // -- Agent Remote Control (kill switch) --

    /**
     * Fetch the current remote-control payload for an agent. When the client
     * was built with a {@link ControlRegistry}, the response is also merged
     * into the registry so subsequent traces immediately observe the latest halt state.
     */
    public AgentControlPayload getAgentControl(String agentName) throws ApiException, IOException {
        String json = request("GET", "/api/sdk/v1/agents/" + encode(agentName) + "/control");
        AgentControlPayload payload = AgentControlPayload.fromJson(json);
        if (controlRegistry != null) {
            controlRegistry.update(payload);
        }
        return payload;
    }

    // -- Key firewall --

    /** List the passes of a team with their limits and what they spent. */
    public String listPasses(String teamId) throws ApiException, IOException {
        return request("GET", "/api/gateway/team/" + encode(teamId) + "/passes");
    }

    /**
     * Stop a pass at once. Answers that are still running are cut off. Only a team
     * admin can start it again, in the NodeLoom app.
     *
     * @param reason shown to your team and in the audit log, or null
     */
    public String stopPass(String teamId, String passId, String reason) throws ApiException, IOException {
        String body = reason == null ? null : new TelemetryEvent().put("reason", reason).toJson();
        return request("POST", "/api/gateway/team/" + encode(teamId) + "/passes/" + encode(passId) + "/stop", body);
    }

    /**
     * List calls made with passes, newest first, in {@code items}. Query parameters:
     * {@code passId}, {@code outcome} (ALLOWED, BLOCKED, WAITING, FAILED or CUT_OFF),
     * {@code page} and {@code size}.
     */
    public String listRequests(String teamId, String queryParams) throws ApiException, IOException {
        String path = "/api/gateway/team/" + encode(teamId) + "/requests";
        if (queryParams != null && !queryParams.isEmpty()) path += "?" + queryParams;
        return request("GET", path);
    }

    private static String encode(String value) {
        // URLEncoder writes a space as "+", which only works in a query, not in a path.
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
