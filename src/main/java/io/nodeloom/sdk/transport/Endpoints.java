package io.nodeloom.sdk.transport;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

/** Checks on the NodeLoom address the SDK sends credentials to. */
public final class Endpoints {

    private Endpoints() {
    }

    /**
     * True when {@code endpoint} would send credentials without TLS to a host
     * other than this machine. Only the exact hosts {@code localhost},
     * {@code 127.0.0.1}, {@code ::1} and names under {@code .localhost} count
     * as this machine, so {@code http://localhost.example.com} is not exempt.
     * Null or empty means the hosted HTTPS default and is safe.
     */
    public static boolean isInsecure(String endpoint) {
        if (endpoint == null || endpoint.isEmpty()) {
            return false;
        }
        URI uri;
        try {
            uri = new URI(endpoint.trim());
        } catch (URISyntaxException e) {
            return true;
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (scheme.equals("https")) {
            return false;
        }
        return !(scheme.equals("http") && isLoopbackHost(uri.getHost()));
    }

    /**
     * Returns a description of the endpoint safe to log: scheme, host and port
     * only, never user info, path or query.
     */
    public static String describe(String endpoint) {
        try {
            URI uri = new URI(endpoint.trim());
            if (uri.getHost() == null) {
                return "(unparseable address)";
            }
            return uri.getScheme() + "://" + uri.getHost() + (uri.getPort() == -1 ? "" : ":" + uri.getPort());
        } catch (URISyntaxException | RuntimeException e) {
            return "(unparseable address)";
        }
    }

    static boolean isLoopbackHost(String host) {
        if (host == null || host.isEmpty()) {
            return false;
        }
        String h = host.toLowerCase(Locale.ROOT);
        if (h.startsWith("[") && h.endsWith("]")) {
            h = h.substring(1, h.length() - 1);
        }
        if (h.endsWith(".")) {
            h = h.substring(0, h.length() - 1);
        }
        return h.equals("localhost") || h.equals("127.0.0.1") || h.equals("::1")
                || h.equals("0:0:0:0:0:0:0:1") || h.endsWith(".localhost");
    }
}
