package io.github.theodoremeyer.simplevoicegeyser.core.session;

import org.junit.jupiter.api.Test;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class SessionNegotiationTest {
    private static final Set<String> REQUIRED_CAPABILITIES =
            Set.of("opus-mic", "opus-decode", "secure-context", "sender-uuid");

    @Test void retainsBuildIdentityAndReportedCapabilities() {
        SessionNegotiation session = new SessionNegotiation("1.2.3", "abc123", Set.of("opus-mic", "opus-decode", "secure-context", "sender-uuid"));
        assertEquals("1.2.3", session.getServerVersion());
        assertEquals("abc123", session.getGitHash());
        assertTrue(session.supports("opus-mic"));
        assertTrue(session.supports("opus-decode"));
        assertFalse(session.supports("legacy-audio"));
        assertTrue(session.supportsAll(REQUIRED_CAPABILITIES));
        SessionNegotiation missingRequiredCapability = new SessionNegotiation(
                "1.2.3", "abc123", Set.of("opus-decode", "secure-context", "sender-uuid"));
        assertFalse(missingRequiredCapability.supportsAll(REQUIRED_CAPABILITIES));
        assertThrows(UnsupportedOperationException.class, () -> session.getCapabilities().add("new-feature"));
    }
}
