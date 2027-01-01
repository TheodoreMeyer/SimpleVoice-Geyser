package io.github.theodoremeyer.simplevoicegeyser.core.server.connection.auth;

import de.maxhenkel.voicechat.api.VoicechatConnection;
import io.github.theodoremeyer.simplevoicegeyser.common.auth.AuthMode;
import io.github.theodoremeyer.simplevoicegeyser.common.auth.AuthRateLimiter;
import io.github.theodoremeyer.simplevoicegeyser.common.auth.AuthTokens;
import io.github.theodoremeyer.simplevoicegeyser.common.auth.ProxyAuthToken;
import io.github.theodoremeyer.simplevoicegeyser.core.SvgCore;
import io.github.theodoremeyer.simplevoicegeyser.core.api.sender.SvgPlayer;
import io.github.theodoremeyer.simplevoicegeyser.core.data.PlayerVcPswd;
import io.github.theodoremeyer.simplevoicegeyser.core.geyser.GeyserHook;

import java.io.File;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Locale;
import java.util.UUID;

/**
 * Handles websocket authentication and connection validation.
 * <p>
 * This class is responsible for:
 * - password validation
 * - bedrock enforcement
 * - permission validation
 * - voice chat compatibility checks
 * - auth rate limiting
 * <p>
 * This class DOES NOT create websocket connections.
 * When credentials are valid but the player is not online / SVC is not ready yet,
 * {@link AuthResponse#pending(UUID)} is returned so the join handler can wait.
 */
public final class ConnectionAuthenticator {

    /**
     * Authentication rate limiter.
     */
    private final AuthRateLimiter authRateLimiter;

    private static final Duration TICKET_TTL = Duration.ofSeconds(60);

    private static final String INVALID_TOKEN_LOGIN =
            "Access Denied: Invalid or expired login. Run /svg token new in game to get a new code.";

    private final String ticketKey = randomTicketKey();

    private final AuthTokens tokens = new AuthTokens(
            new File(SvgCore.getPlatform().getDataFolder(), "auth-tokens.json"),
            () -> Duration.ofDays(Math.max(1, SvgCore.getConfig().AUTH_TOKEN_LIFETIME_DAYS.get()))
    );

    /**
     * Creates the authenticator.
     */
    public ConnectionAuthenticator() {
        this.authRateLimiter = new AuthRateLimiter(
                SvgCore.getConfig().MAX_AUTH_FAILURES.get(),
                Duration.ofMinutes(SvgCore.getConfig().AUTH_FAILURE_DURATION.get()),
                Duration.ofMinutes(SvgCore.getConfig().AUTH_LOCK_DURATION.get()),
                msg -> SvgCore.getLogger().warning(msg)
        );
    }

    public record Login(AuthResponse auth, String username, String token) {
        private static Login failure(String message) {
            return new Login(AuthResponse.failure(message), null, null);
        }
    }

    public AuthMode mode() {
        return AuthMode.of(SvgCore.getConfig().AUTH_TYPE.get());
    }

    public AuthTokens tokens() {
        return tokens;
    }

    public Login login(String username, String password, String code, String token) {
        try {
            AuthMode mode = mode();
            if (mode.token()) {
                Login byToken = tokenLogin(code, token);
                if (byToken != null) {
                    return byToken;
                }
            }
            if (!mode.password()) {
                return Login.failure(INVALID_TOKEN_LOGIN);
            }

            username = normalizeUsername(username);
            if (username.isEmpty()) {
                return Login.failure("Username required.");
            }

            String authKey = username.toLowerCase(Locale.ROOT);
            if (!authRateLimiter.allow(authKey)) {
                return Login.failure(mode.token()
                        ? "Too many failed login attempts. Try again later."
                        : "Too many failed login attempts. Reset your password in-game with /svg pswd [password].");
            }

            PlayerVcPswd passwordManager = SvgCore.getPasswordManager();
            UUID uuid = passwordManager.getUUID(username);
            if (uuid == null
                    || !passwordManager.isPasswordSet(username)
                    || !passwordManager.validatePassword(username, password)) {
                authRateLimiter.recordFailure(authKey);
                return Login.failure("Access Denied: Invalid username or password.");
            }

            authRateLimiter.reset(authKey);
            return new Login(AuthResponse.pending(uuid), username, null);
        } catch (Exception e) {
            SvgCore.getLogger().error("Authenticator: Unexpected authentication failure", e);
            return Login.failure("Internal server error.");
        }
    }

    private Login tokenLogin(String code, String token) {
        if (token != null && !token.isEmpty()) {
            AuthTokens.Session session = tokens.validate(token);
            return session == null ? Login.failure(INVALID_TOKEN_LOGIN)
                    : new Login(AuthResponse.pending(session.uuid()), session.username(), null);
        }
        AuthTokens.Issued issued = tokens.redeemCode(code);
        return issued == null ? null
                : new Login(AuthResponse.pending(issued.uuid()), issued.username(), issued.token());
    }

    public AuthResponse admit(UUID uuid, String username, boolean proxied) {
        try {
            AuthResponse bedrockResult = validateBedrock(uuid);
            if (!bedrockResult.success()) {
                return bedrockResult;
            }

            SvgPlayer player = SvgCore.getPlayerManager().getPlayer(uuid);

            if (player == null && proxied) {
                return AuthResponse.failure("Timeout: You didn’t join the server in time.");
            }

            if (player == null) {
                // Floodgate / linked accounts: password UUID can lag behind the online UUID.
                // Only remap when Floodgate/Bedrock identity is involved — never for arbitrary
                // Java name matches (Steve password must not bind to online .Steve).
                SvgPlayer byName = SvgCore.getPlayerManager().findOnlineByUsername(username);
                if (byName == null) {
                    return AuthResponse.pending(uuid);
                }
                UUID onlineUuid = byName.getUniqueId();
                if (!onlineUuid.equals(uuid)) {
                    boolean floodgateRelated = GeyserHook.isFloodgatePlayer(onlineUuid)
                            || GeyserHook.isFloodgatePlayer(uuid);
                    if (!floodgateRelated) {
                        return AuthResponse.pending(uuid);
                    }
                    SvgCore.getLogger().warning(
                            "[Authenticator] Account UUID " + uuid
                                    + " does not match online Floodgate player " + byName.getName()
                                    + " (" + onlineUuid + "). Using online UUID. "
                                    + "Re-run /svg pswd in-game to refresh the account."
                    );
                    uuid = onlineUuid;
                }
                player = byName;
            }

            AuthResponse permissionResult = validatePermissions(player);
            if (!permissionResult.success()) {
                return permissionResult;
            }

            AuthResponse voiceChatResult = validateVoiceChat(uuid);
            if (!voiceChatResult.success()) {
                if ("pending".equals(voiceChatResult.message())) {
                    return AuthResponse.pending(uuid);
                }
                return voiceChatResult;
            }

            return AuthResponse.success(uuid, player);
        } catch (Exception e) {
            SvgCore.getLogger().error("Authenticator: Unexpected authentication failure", e);
            return AuthResponse.failure("Internal server error.");
        }
    }

    public record Redeemed(ProxyAuthToken.Claims claims, boolean proxied) {}

    public String issueTicket(UUID uuid, String username,
                              String clientType, String clientVersion, String clientBuild) {
        return ProxyAuthToken.create(uuid, username, ticketKey, TICKET_TTL,
                clientType, clientVersion, clientBuild);
    }

    public Redeemed redeemTicket(String ticket) {
        ProxyAuthToken.Claims claims = ProxyAuthToken.validate(ticket, ticketKey);
        if (claims != null) {
            return new Redeemed(claims, false);
        }
        if (!isProxyTokenAuthenticationConfigured()) {
            return null;
        }
        claims = ProxyAuthToken.validate(ticket, SvgCore.getConfig().PROXY_SHARED_SECRET.get());
        return claims == null ? null : new Redeemed(claims, true);
    }

    /**
     * Checks whether proxy token authentication is enabled and configured.
     *
     * @return true if proxy tickets may be redeemed
     */
    private boolean isProxyTokenAuthenticationConfigured() {
        if (!SvgCore.getConfig().PROXY_ENABLED.get()) {
            return false;
        }

        String secret = SvgCore.getConfig().PROXY_SHARED_SECRET.get();

        return secret != null && !secret.isBlank();
    }

    /**
     * Validates geyser/bedrock restrictions.
     *
     * @param uuid player uuid
     * @return auth response
     */
    private AuthResponse validateBedrock(UUID uuid) {

        Boolean bedrock =
                GeyserHook.isBedrock(uuid);

        boolean requireBedrock =
                SvgCore.getConfig().REQUIRE_BEDROCK.get();

        if (bedrock == null) {

            if (requireBedrock) {

                SvgCore.getLogger().warning(
                        "Unable to enforce: " +
                                "client.requireBedrock. " +
                                "Please install floodgate or geyser."
                );
            }

            return AuthResponse.ok();
        }

        if (!bedrock && requireBedrock) {
            return AuthResponse.failure(
                    "Access Denied: " + "You must be a Bedrock player to join!"
            );
        }

        return AuthResponse.ok();
    }

    /**
     * Validates player permissions.
     *
     * @param player player
     * @return auth response
     */
    private AuthResponse validatePermissions(
            SvgPlayer player
    ) {

        if (!player.hasPermission("svg.vc.join")) {

            return AuthResponse.failure(
                    "Access Denied. " +
                            "You may have been banned from vc."
            );
        }

        return AuthResponse.ok();
    }

    /**
     * Validates Simple Voice Chat compatibility.
     * Returns failure with message {@code "pending"} when the SVC connection is not ready yet.
     *
     * @param uuid player uuid
     * @return auth response
     */
    private AuthResponse validateVoiceChat(
            UUID uuid
    ) {

        if (SvgCore.getBridge().getVcServerApi() == null) {
            SvgCore.getLogger().warning(
                    "[Authenticator] VoiceChatServerApi is null."
            );

            return AuthResponse.failure(
                    "Voice chat server unavailable."
            );
        }

        VoicechatConnection connection =
                SvgCore.getBridge().getVcServerApi().getConnectionOf(uuid);

        if (connection == null) {
            return AuthResponse.failure("pending");
        }

        if (connection.isInstalled()) {
            return AuthResponse.failure(
                    "Access Denied: " + "Please remove the Simple Voice Chat mod."
            );
        }

        return AuthResponse.ok();
    }

    /**
     * Clears auth failures for a user.
     *
     * @param username username
     */
    public void clearFailures(String username) {
        if (username == null) {
            return;
        }
        authRateLimiter.reset(username.toLowerCase(Locale.ROOT));
    }

    private static String randomTicketKey() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /**
     * Normalizes usernames safely.
     *
     * @param username raw username
     * @return normalized username
     */
    private String normalizeUsername(String username) {
        if (username == null) {
            return "";
        }

        return username.trim();
    }
}
