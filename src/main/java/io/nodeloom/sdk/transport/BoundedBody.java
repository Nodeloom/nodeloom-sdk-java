package io.nodeloom.sdk.transport;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Reads HTTP response bodies with an upper size bound.
 *
 * <p>Used by the SDK for responses from NodeLoom, so a misbehaving or hostile
 * endpoint cannot make the SDK buffer an unbounded body in memory.</p>
 */
public final class BoundedBody {

    /** Limit for telemetry, control and ask responses: 1 MiB. */
    public static final int DEFAULT_LIMIT_BYTES = 1024 * 1024;

    private BoundedBody() {
    }

    /**
     * Reads the stream as UTF-8 and closes it.
     *
     * @throws ResponseTooLargeException if the body is longer than {@code limitBytes}
     */
    public static String read(InputStream in, int limitBytes) throws IOException {
        if (in == null) {
            return "";
        }
        try (InputStream stream = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(limitBytes, 8192));
            byte[] buffer = new byte[8192];
            long total = 0;
            int n;
            while ((n = stream.read(buffer)) != -1) {
                total += n;
                if (total > limitBytes) {
                    throw new ResponseTooLargeException(limitBytes);
                }
                out.write(buffer, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
