package io.nodeloom.sdk.transport;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EndpointsTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "https://api.nodeloom.io", "HTTPS://api.nodeloom.io", "http://localhost", "http://localhost:8080/",
            "http://127.0.0.1:8080", "http://[::1]:8080", "http://LOCALHOST", "http://app.localhost:3000"})
    void treatsHttpsAndThisMachineAsSafe(String endpoint) {
        assertFalse(Endpoints.isInsecure(endpoint), endpoint);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://api.nodeloom.io", "http://localhost.evil.com", "http://evil.com/localhost",
            "http://127.0.0.1.evil.com", "http://evil.com/?h=127.0.0.1", "http://user:localhost@evil.com",
            "http://10.0.0.5", "ftp://localhost", "localhost:8080", "not a url"})
    void flagsPlainHttpToOtherHosts(String endpoint) {
        assertTrue(Endpoints.isInsecure(endpoint), endpoint);
    }

    @Test
    void nullOrEmptyMeansTheHostedDefault() {
        assertFalse(Endpoints.isInsecure(null));
        assertFalse(Endpoints.isInsecure(""));
    }

    @Test
    void describeLeavesOutUserInfoPathAndQuery() {
        assertEquals("http://evil.com:8080", Endpoints.describe("http://user:secret@evil.com:8080/p?token=abc"));
        assertEquals("(unparseable address)", Endpoints.describe("not a url"));
    }
}
