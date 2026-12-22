package io.nodeloom.sdk.transport;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class BoundedBodyTest {

    @Test
    void readsBodiesUpToTheLimit() throws Exception {
        String text = "héllo".repeat(10);
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        assertEquals(text, BoundedBody.read(new ByteArrayInputStream(bytes), bytes.length));
        assertEquals("", BoundedBody.read(null, 10));
    }

    @Test
    void rejectsBodiesPastTheLimit() {
        byte[] bytes = new byte[11];
        ResponseTooLargeException e = assertThrows(ResponseTooLargeException.class,
                () -> BoundedBody.read(new ByteArrayInputStream(bytes), 10));
        assertEquals(10, e.getLimitBytes());
        assertTrue(e.getMessage().contains("larger than 10 bytes"));
    }
}
