package io.github.theodoremeyer.simplevoicegeyser.common.auth;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthTokensTest {
    private final UUID player = UUID.randomUUID();
    private final AtomicLong now = new AtomicLong(1_000_000);

    @TempDir
    Path dir;

    private AuthTokens open() {
        return new AuthTokens(new File(dir.toFile(), "tokens.json"), () -> Duration.ofDays(7), now::get);
    }

    @Test
    void codeIsSingleUseAndTradesForAToken() {
        AuthTokens tokens = open();
        String code = tokens.newCode(player, "Steve");

        assertEquals(8, code.length());
        AuthTokens.Issued issued = tokens.redeemCode(" " + code.toLowerCase() + " ");
        assertNotNull(issued);
        assertEquals(player, issued.uuid());
        assertEquals("Steve", issued.username());
        assertNull(tokens.redeemCode(code));
        assertEquals(player, tokens.validate(issued.token()).uuid());
    }

    @Test
    void codeExpiresAndANewCodeReplacesTheOldOne() {
        AuthTokens tokens = open();
        String expired = tokens.newCode(player, "Steve");
        now.addAndGet(Duration.ofMinutes(6).toMillis());
        assertNull(tokens.redeemCode(expired));

        String first = tokens.newCode(player, "Steve");
        String second = tokens.newCode(player, "Steve");
        assertNull(tokens.redeemCode(first));
        assertNotNull(tokens.redeemCode(second));
        assertNull(tokens.redeemCode(null));
        assertNull(tokens.redeemCode("WRONG123"));
    }

    @Test
    void tokenExpires() {
        AuthTokens tokens = open();
        String token = tokens.redeemCode(tokens.newCode(player, "Steve")).token();

        assertNull(tokens.validate(token + "x"));
        assertNull(tokens.validate(""));
        assertNull(tokens.validate(null));

        now.addAndGet(Duration.ofDays(8).toMillis());
        assertNull(tokens.validate(token));
        assertTrue(tokens.list(player).isEmpty());
    }

    @Test
    void revokeRemovesOneOrAllOfAPlayersLoginsOnly() {
        AuthTokens tokens = open();
        UUID other = UUID.randomUUID();
        String first = tokens.redeemCode(tokens.newCode(player, "Steve")).token();
        String second = tokens.redeemCode(tokens.newCode(player, "Steve")).token();
        String alex = tokens.redeemCode(tokens.newCode(other, "Alex")).token();

        assertEquals(2, tokens.list(player).size());
        assertEquals(0, tokens.revoke(player, 3));
        assertEquals(1, tokens.revoke(player, 1));
        assertNull(tokens.validate(first));
        assertNotNull(tokens.validate(second));

        assertEquals(1, tokens.revoke(player, 0));
        assertNull(tokens.validate(second));
        assertNotNull(tokens.validate(alex));
    }

    @Test
    void savedLoginsSurviveARestartWithoutStoringTheToken() throws Exception {
        AuthTokens tokens = open();
        String token = tokens.redeemCode(tokens.newCode(player, "Steve")).token();

        assertNotNull(open().validate(token));
        assertFalse(Files.readString(new File(dir.toFile(), "tokens.json").toPath()).contains(token));
    }
}
