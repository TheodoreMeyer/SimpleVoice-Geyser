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

        AuthTokens.Issued issued = tokens.redeemCode("steve", code);
        assertNotNull(issued);
        assertEquals(player, issued.uuid());
        assertNull(tokens.redeemCode("steve", code));
        assertNotNull(tokens.validate("Steve", issued.token()));
    }

    @Test
    void codeExpiresAndDiesAfterRepeatedWrongGuesses() {
        AuthTokens tokens = open();
        String code = tokens.newCode(player, "Steve");
        now.addAndGet(Duration.ofMinutes(6).toMillis());
        assertNull(tokens.redeemCode("Steve", code));

        String fresh = tokens.newCode(player, "Steve");
        String wrong = fresh.equals("000000") ? "000001" : "000000";
        for (int i = 0; i < 5; i++) {
            assertNull(tokens.redeemCode("Steve", wrong));
        }
        assertNull(tokens.redeemCode("Steve", fresh));
    }

    @Test
    void tokenIsBoundToItsUsernameAndExpires() {
        AuthTokens tokens = open();
        String token = tokens.redeemCode("Steve", tokens.newCode(player, "Steve")).token();

        assertNull(tokens.validate("Alex", token));
        assertNull(tokens.validate("Steve", token + "x"));
        assertNull(tokens.validate("Steve", ""));

        now.addAndGet(Duration.ofDays(8).toMillis());
        assertNull(tokens.validate("Steve", token));
        assertTrue(tokens.list(player).isEmpty());
    }

    @Test
    void revokeRemovesOneOrAllOfAPlayersLoginsOnly() {
        AuthTokens tokens = open();
        UUID other = UUID.randomUUID();
        String first = tokens.redeemCode("Steve", tokens.newCode(player, "Steve")).token();
        String second = tokens.redeemCode("Steve", tokens.newCode(player, "Steve")).token();
        String alex = tokens.redeemCode("Alex", tokens.newCode(other, "Alex")).token();

        assertEquals(2, tokens.list(player).size());
        assertEquals(0, tokens.revoke(player, 3));
        assertEquals(1, tokens.revoke(player, 1));
        assertNull(tokens.validate("Steve", first));
        assertNotNull(tokens.validate("Steve", second));

        assertEquals(1, tokens.revoke(player, 0));
        assertNull(tokens.validate("Steve", second));
        assertNotNull(tokens.validate("Alex", alex));
    }

    @Test
    void savedLoginsSurviveARestartWithoutStoringTheToken() throws Exception {
        AuthTokens tokens = open();
        String token = tokens.redeemCode("Steve", tokens.newCode(player, "Steve")).token();

        assertNotNull(open().validate("Steve", token));
        assertFalse(Files.readString(new File(dir.toFile(), "tokens.json").toPath()).contains(token));
    }
}
