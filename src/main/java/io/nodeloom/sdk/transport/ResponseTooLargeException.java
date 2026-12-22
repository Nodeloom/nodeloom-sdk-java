package io.nodeloom.sdk.transport;

import java.io.IOException;

/**
 * Thrown when a response from NodeLoom is larger than the SDK accepts.
 * The SDK stops reading at the limit instead of holding an unbounded body in memory.
 */
public final class ResponseTooLargeException extends IOException {

    private static final long serialVersionUID = 1L;

    private final long limitBytes;

    public ResponseTooLargeException(long limitBytes) {
        super("Response from NodeLoom is larger than " + limitBytes + " bytes. Check NODELOOM_ENDPOINT.");
        this.limitBytes = limitBytes;
    }

    /** The largest body accepted, in bytes. */
    public long getLimitBytes() {
        return limitBytes;
    }
}
