# NodeLoom Java SDK

[NodeLoom](https://nodeloom.io) is a firewall for AI agents. It limits what they may spend and do, keeps your provider keys out of their reach, and asks a person before something important happens.

You do not need this SDK to use a pass: any OpenAI or Claude client works (see [Use a pass](#use-a-pass)). The SDK adds four things:

- **Ask a person**: one line before a payment or a delete, and your app goes on or stops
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
    <version>0.12.0</version>
</dependency>
```

### Gradle

```groovy
implementation 'io.nodeloom:nodeloom-sdk:0.12.0'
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
            span.setOutput(Map.of("response", "NodeLoom is a firewall for AI agents."));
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

## Ask a person

Give your app a pass and set two variables: `NODELOOM_PASS`, and `NODELOOM_ENDPOINT` if you host NodeLoom yourself.

```java
import io.nodeloom.sdk.ask.Answer;
import io.nodeloom.sdk.ask.PassClient;

// Reads NODELOOM_PASS and NODELOOM_ENDPOINT
Answer answer = PassClient.fromEnvironment()
        .ask("send_payment", Map.of("amount", 4200, "recipient", "ACME"));
if (answer.isApproved()) {
    sendPayment(4200, "ACME");
}
```

The rules and policies of your team answer at once, or a person decides in NodeLoom or Slack, and sees every detail you send. The call waits until then. Without a decision the request expires after 24 hours.

Only `approved` means yes. The status can also be `refused` or `expired`, and problems such as a stopped pass raise an error. Rules for an action start with `app/`, like `app/send_payment`.

Each call is a question of its own. If your app may restart while it waits, set your own key: asking again with the same key and details returns to the first question. A `Duration` limits how long you wait, and asking again with the same key picks the question up later.

`new PassClient(token, endpoint)` takes the pass and the address from your code instead. `ask(action, details, key, timeout)` sets a key and a time limit.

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

The stop signal relies on your code checking it, and the SDK keeps the last answer it got. If NodeLoom can't be reached, the SDK treats the agent as not stopped and lets it run. Passes are different: NodeLoom checks them on the server for every call, so a stopped pass is refused even when the SDK is offline.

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
