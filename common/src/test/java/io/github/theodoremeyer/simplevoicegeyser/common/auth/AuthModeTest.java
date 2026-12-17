package io.github.theodoremeyer.simplevoicegeyser.common.auth;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthModeTest {

    @Test
    void parsesConfigValuesAndFallsBackToPassword() {
        assertEquals(AuthMode.TOKEN, AuthMode.of(" Token "));
        assertEquals(AuthMode.BOTH, AuthMode.of("both"));
        assertEquals(AuthMode.PASSWORD, AuthMode.of("password"));
        assertEquals(AuthMode.PASSWORD, AuthMode.of("jwt"));
        assertEquals(AuthMode.PASSWORD, AuthMode.of(null));
    }

    @Test
    void eachModeEnablesTheRightLogins() {
        assertTrue(AuthMode.PASSWORD.password());
        assertFalse(AuthMode.PASSWORD.token());
        assertFalse(AuthMode.TOKEN.password());
        assertTrue(AuthMode.TOKEN.token());
        assertTrue(AuthMode.BOTH.password() && AuthMode.BOTH.token());
        assertEquals("both", AuthMode.BOTH.wire());
    }
}
