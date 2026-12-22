package io.nodeloom.sdk.event;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class JsonReaderTest {

    @Test
    void parsesEmptyObject() {
        assertEquals(Map.of(), JsonReader.parseObject("{}"));
    }

    @Test
    void parsesPrimitivesAndNesting() {
        Map<String, Object> result = JsonReader.parseObject(
                "{\"name\":\"alice\",\"age\":42,\"active\":true,\"score\":3.14,\"tags\":[\"a\",\"b\"]," +
                "\"meta\":{\"key\":null}}");
        assertEquals("alice", result.get("name"));
        assertEquals(42L, result.get("age"));
        assertEquals(Boolean.TRUE, result.get("active"));
        assertEquals(3.14, result.get("score"));
        @SuppressWarnings("unchecked")
        List<Object> tags = (List<Object>) result.get("tags");
        assertEquals(List.of("a", "b"), tags);
        @SuppressWarnings("unchecked")
        Map<String, Object> meta = (Map<String, Object>) result.get("meta");
        assertNull(meta.get("key"));
    }

    @Test
    void handlesEscapedStrings() {
        Map<String, Object> result = JsonReader.parseObject("{\"text\":\"line1\\nline2\\t\\\"quoted\\\"\"}");
        assertEquals("line1\nline2\t\"quoted\"", result.get("text"));
    }

    @Test
    void rejectsTrailingGarbage() {
        assertThrows(JsonReader.JsonParseException.class,
                () -> JsonReader.parseObject("{\"k\":1} extra"));
    }

    @Test
    void returnsEmptyMapForBlankInput() {
        assertTrue(JsonReader.parseObject(null).isEmpty());
        assertTrue(JsonReader.parseObject("").isEmpty());
    }

    @Test
    void rejectsMalformedNumbers() {
        // Double exponent, leading zeros, and dangling decimals must throw per RFC 8259.
        assertThrows(JsonReader.JsonParseException.class,
                () -> JsonReader.parseObject("{\"n\":1e+5e+2}"));
        assertThrows(JsonReader.JsonParseException.class,
                () -> JsonReader.parseObject("{\"n\":01}"));
        assertThrows(JsonReader.JsonParseException.class,
                () -> JsonReader.parseObject("{\"n\":1.}"));
        assertThrows(JsonReader.JsonParseException.class,
                () -> JsonReader.parseObject("{\"n\":1e}"));
    }

    @Test
    void acceptsValidScientificAndNegatives() {
        assertEquals(1.5e10, ((Number) JsonReader.parseObject("{\"n\":1.5e10}").get("n")).doubleValue());
        assertEquals(-42L, JsonReader.parseObject("{\"n\":-42}").get("n"));
        assertEquals(1.0e-5, ((Number) JsonReader.parseObject("{\"n\":1e-5}").get("n")).doubleValue());
    }

    @Test
    void acceptsNestingUpToTheLimit() {
        String doc = "[".repeat(JsonReader.MAX_DEPTH) + "]".repeat(JsonReader.MAX_DEPTH);
        assertNotNull(JsonReader.parse(doc));
        // Siblings do not add up: depth is tracked per path, not per document.
        String wide = "{\"a\":" + "[".repeat(JsonReader.MAX_DEPTH - 1) + "]".repeat(JsonReader.MAX_DEPTH - 1)
                + ",\"b\":" + "{\"c\":".repeat(JsonReader.MAX_DEPTH - 1) + "1" + "}".repeat(JsonReader.MAX_DEPTH - 1) + "}";
        assertNotNull(JsonReader.parse(wide));
    }

    @Test
    void rejectsNestingBeyondTheLimit() {
        String doc = "[".repeat(JsonReader.MAX_DEPTH + 1) + "]".repeat(JsonReader.MAX_DEPTH + 1);
        JsonReader.JsonParseException e = assertThrows(JsonReader.JsonParseException.class, () -> JsonReader.parse(doc));
        assertTrue(e.getMessage().contains("nested deeper than 64"));
    }

    @Test
    void deeplyNestedHostileInputThrowsParseExceptionNotStackOverflow() {
        String doc = "{\"a\":".repeat(100_000) + "1" + "}".repeat(100_000);
        assertThrows(JsonReader.JsonParseException.class, () -> JsonReader.parseObject(doc));
    }
}
