package io.github.theodoremeyer.simplevoicegeyser.core.api.data;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SvgConfigDefaultsTest {

    @Test
    void authKeysAreRegisteredSoApplyDefaultsAddsThemToOldConfigs() {
        Map<String, Object> defaults = SvgConfig.codeDefaults();

        assertEquals("password", defaults.get("server.security.auth-type"));
        assertEquals(7, defaults.get("server.security.token-lifetime-days"));
    }
}
