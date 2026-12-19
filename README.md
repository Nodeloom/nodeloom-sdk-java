# NodeLoom Java SDK

[NodeLoom](https://nodeloom.io) is a firewall for AI keys. Your apps and agents get a pass instead of the real key, with spending, model and tool limits, and you can shut a pass off at once.

You do not need this SDK to use a pass: any OpenAI or Claude client works (see [Use a pass](#use-a-pass)). The SDK adds three things:

- **Agent activity**: see each agent run, its model calls, tool calls and token usage in NodeLoom
- **Guardrail checks**: check text for prompt injection, personal data and your own rules
- **Remote stop**: an agent you stop in NodeLoom can no longer start new runs

## Features

- Fire-and-forget telemetry that never blocks or crashes your application
- Zero external runtime dependencies (only Java standard library)
- Automatic batching and retry with exponential backoff
- `AutoCloseable` support for try-with-resources
- Thread-safe client with builder pattern configuration
- Bounded in-memory queue prevents unbounded memory growth
- Built-in JSON serialization

## Requirements

- Java 11+
- Maven 3.x

## Installation

### Maven

```xml
<dependency>
    <groupId>io.nodeloom</groupId>
    <artifactId>nodeloom-sdk</artifactId>
    <version>0.11.0</version>
</dependency>
```

### Gradle

```groovy
implementation 'io.nodeloom:nodeloom-sdk:0.11.0'
```

## Quick Start

```java
import io.nodeloom.sdk.*;
import java.util.Map;

try (NodeLoom client = NodeLoom.builder()
        .apiKey("sdk_your_api_key")
        .build()) {

    try (Trace trace = client.trace("my-agent")
            .input(Map.of("query", "What is NodeLoom?"))
            .start()) {

        try (Span span = trace.span("llm-call", SpanType.LLM)) {
            span.setInput(Map.of("prompt", "What is NodeLoom?"));
            span.setOutput(Map.of("response", "NodeLoom is a firewall for AI keys."));
            span.setTokenUsage(15, 20, "gpt-5.6-terra");
        }
    }
}
```

## Use a pass

Create a pass in NodeLoom, then change the key and the address in the client you already use. Nothing else changes, and the real key never reaches your app.

```java
OpenAIClient openai = OpenAIOkHttpClient.builder()
        .baseUrl("https://api.nodeloom.io/gw/openai/v1")
        .apiKey("nlp_your_pass")
        .build();

AnthropicClient claude = AnthropicOkHttpClient.builder()
        .baseUrl("https://api.nodeloom.io/gw/anthropic")
        .apiKey("nlp_your_pass")
        .build();
```

| Provider | Address |
|----------|---------|
| OpenAI | `https://api.nodeloom.io/gw/openai/v1` |
| Claude | `https://api.nodeloom.io/gw/anthropic` |

If you host NodeLoom yourself, use your own address instead of `https://api.nodeloom.io`. A pass (`nlp_...`) is for model and tool calls. The SDK itself uses an API token (`sdk_...`).

## Traces and Spans

A **trace** represents a single end-to-end agent execution. A **span** represents a unit of work within a trace.

### Trace Lifecycle

```java
// Create a trace (not yet started)
Trace trace = client.trace("my-agent");

// Set input before starting
trace.input(Map.of("query", "hello"));

// Start the trace (emits trace_start event)
trace.start();

// Create spans...
Span span = trace.span("operation", SpanType.LLM);
span.setOutput(Map.of("result", "..."));
span.end();

// End the trace (emits trace_end event)
trace.end(TraceStatus.SUCCESS, Map.of("result", "done"), null);
```

### Span Types

| Type | Description |
|------|-------------|
| `SpanType.LLM` | Language model call |
| `SpanType.TOOL` | Tool or function invocation |
| `SpanType.RETRIEVAL` | Vector search or data retrieval |
| `SpanType.CHAIN` | Pipeline or chain of steps |
| `SpanType.AGENT` | Sub-agent invocation |
| `SpanType.CUSTOM` | User-defined operation |

### Nested Spans

```java
try (Span parent = trace.span("agent-step", SpanType.AGENT)) {
    try (Span child = parent.span("llm-call", SpanType.LLM)) {
        child.setInput(Map.of("prompt", "Hello"));
        child.setOutput(Map.of("response", "Hi there!"));
        child.setTokenUsage(10, 20, "gpt-5.6-terra");
    }
}
```

Child spans are automatically ended when their parent span closes.

### Error Handling

```java
try (Span span = trace.span("risky-call", SpanType.TOOL)) {
    span.setError("Connection timeout");
    // span status is automatically set to "error"
}

trace.end(TraceStatus.ERROR, null, "Agent execution failed");
```

Using `setError()` on a trace makes the auto-close mark it as `ERROR`:

```java
try (Trace trace = client.trace("my-agent").start()) {
    try {
        // ... agent logic ...
    } catch (Exception e) {
        trace.setError(e.getMessage());
        throw e;
    }
}
// trace automatically ends with ERROR status
```

## Guardrail Checks

```java
// The team is taken from your API token, so the first argument can be null.
String result = client.api().checkGuardrails(null,
        "{\"text\":\"...\",\"detectPromptInjection\":true,\"redactPii\":true,\"agentName\":\"my-agent\"}");
```

The answer is JSON. Do not send the text to the model when `passed` is `false`.

The check runs on the text you send. It does not look at anything you do not pass to it.

## Remote Stop

When someone stops an agent, or the whole team, in NodeLoom, the SDK learns about it with the next batch of activity or within 60 seconds, and throws `AgentHaltedException` when the agent starts a new trace:

```java
import io.nodeloom.sdk.control.AgentHaltedException;

try (Trace trace = client.trace("my-agent").start()) {
    // ...
} catch (AgentHaltedException stopped) {
    System.out.println("Stopped: " + stopped.getReason());
}
```

A program that has just started does not know about an earlier stop until its first batch. Call `client.api().getAgentControl("my-agent")` first if that matters.

This stops agents that use the SDK to start their runs. To cut off model access no matter what the agent does, stop its pass. New calls are refused at once, and answers that are still running are cut off within seconds. The API token needs the Operator role for this:

```java
client.api().stopPass(teamId, passId, "Key may have leaked");
```

## API Access

`client.api()` reads data from NodeLoom: agent runs, passes, calls, costs, metrics and stored keys (names only, never the key). An API token can read, run guardrail checks, report activity, and stop agents and passes. It cannot change anything else, so an agent that is taken over cannot lift its own limits. Make changes in the NodeLoom app.

## Configuration

```java
NodeLoom client = NodeLoom.builder()
    .apiKey("sdk_your_api_key")        // required
    .endpoint("https://api.nodeloom.io") // default
    .environment("production")          // default
    .agentVersion("1.0.0")             // optional
    .maxQueueSize(10_000)              // default
    .maxBatchSize(100)                 // default
    .flushIntervalMs(5_000)            // default
    .maxRetries(3)                     // default
    .baseRetryDelayMs(1_000)           // default
    .httpTimeoutMs(10_000)             // default
    .controlPollIntervalMs(60_000)     // default
    .build();
```

| Parameter | Default | Description |
|-----------|---------|-------------|
| `apiKey` | *required* | SDK API key (starts with `sdk_`) |
| `endpoint` | `https://api.nodeloom.io` | NodeLoom API base URL |
| `environment` | `production` | Deployment environment label |
| `agentVersion` | `null` | Version string for the agent |
| `maxQueueSize` | `10,000` | Max queued events before dropping |
| `maxBatchSize` | `100` | Max events per batch |
| `flushIntervalMs` | `5,000` | Milliseconds between automatic flushes |
| `maxRetries` | `3` | Retry attempts for failed requests |
| `baseRetryDelayMs` | `1,000` | Base delay for exponential backoff |
| `controlPollIntervalMs` | `60,000` | Milliseconds between checks for a remote stop, 0 to turn them off |
| `httpTimeoutMs` | `10,000` | HTTP request timeout |

## Building

```bash
mvn clean install
```

## Running Tests

```bash
mvn test
```

## License

MIT
