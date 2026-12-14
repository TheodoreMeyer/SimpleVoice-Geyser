package io.github.theodoremeyer.simplevoicegeyser.common.auth;

import org.json.JSONObject;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Signed short-lived single-use login ticket. A backend or the proxy mints it after checking a
 * credential; the WebSocket upgrade then carries only this ticket (see {@link LoginSubprotocol}).
 */
public final class ProxyAuthToken {

    private static final String HMAC_ALG = "HmacSHA256";
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64D = Base64.getUrlDecoder();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final ConcurrentHashMap<String, Long> USED_NONCES = new ConcurrentHashMap<>();

    private ProxyAuthToken() {}

    /**
     * Parsed payload of a validated proxy auth token.
     *
     * @param uuid      UUID of the player the token was issued for
     * @param username  username of the player the token was issued for
     * @param expiresAt epoch second at which the token expires
     * @param nonce     random value unique to this token issuance
     * @param clientType    client kind reported at login ({@code Web} or {@code Svg-App}), or empty
     * @param clientVersion server release the client was built for, or empty
     * @param clientBuild   client build id, or empty
     */
    public record Claims(UUID uuid, String username, long expiresAt, String nonce,
                         String clientType, String clientVersion, String clientBuild) {}

    /**
     * Create a new signed, short-lived proxy auth token for a player session.
     *
     * @param uuid     UUID of the player to issue the token for
     * @param username username of the player to issue the token for
     * @param secret   shared secret used to sign the token; must match the secret used for validation
     * @param ttl      how long the token stays valid; values below one second are treated as one second
     * @return the signed token as {@code base64url(payload) + "." + base64url(signature)}
     */
    public static String create(UUID uuid, String username, String secret, Duration ttl) {
        return create(uuid, username, secret, ttl, "", "", "");
    }

    public static String create(UUID uuid, String username, String secret, Duration ttl,
                                String clientType, String clientVersion, String clientBuild) {
        long now = Instant.now().getEpochSecond();
        JSONObject payload = new JSONObject();
        payload.put("uuid", uuid.toString());
        payload.put("username", username);
        payload.put("iat", now);
        payload.put("exp", now + Math.max(1, ttl.getSeconds()));
        payload.put("nonce", randomNonce());
        payload.put("ct", clientType == null ? "" : clientType);
        payload.put("cv", clientVersion == null ? "" : clientVersion);
        payload.put("cb", clientBuild == null ? "" : clientBuild);

        String payloadB64 = B64.encodeToString(payload.toString().getBytes(StandardCharsets.UTF_8));
        String sigB64 = B64.encodeToString(sign(payloadB64, secret));
        return payloadB64 + "." + sigB64;
    }

    /**
     * Validate a signed proxy auth token against the shared secret.
     * <p>
     * The token is rejected if it is malformed, the signature does not match,
     * its {@code exp} claim is in the past, or it has already been used.
     *
     * @param token  token string produced by {@link #create(UUID, String, String, Duration)}
     * @param secret shared secret the token was signed with
     * @return the parsed claims if the token is valid and unexpired, otherwise {@code null}
     */
    public static Claims validate(String token, String secret) {
        if (token == null || token.isBlank() || secret == null || secret.isBlank()) {
            return null;
        }

        int dot = token.indexOf('.');
        if (dot <= 0 || dot >= token.length() - 1) {
            return null;
        }

        String payloadB64 = token.substring(0, dot);
        String sigB64 = token.substring(dot + 1);

        byte[] expected = sign(payloadB64, secret);
        byte[] actual;
        try {
            actual = B64D.decode(sigB64);
        } catch (IllegalArgumentException e) {
            return null;
        }

        if (!MessageDigest.isEqual(expected, actual)) {
            return null;
        }

        JSONObject payload;
        try {
            String json = new String(B64D.decode(payloadB64), StandardCharsets.UTF_8);
            payload = new JSONObject(json);
        } catch (Exception e) {
            return null;
        }

        long exp = payload.optLong("exp", 0L);
        if (exp <= Instant.now().getEpochSecond()) {
            return null;
        }

        try {
            Claims claims = new Claims(
                    UUID.fromString(payload.getString("uuid")),
                    payload.optString("username", ""),
                    exp,
                    payload.optString("nonce", ""),
                    payload.optString("ct", ""),
                    payload.optString("cv", ""),
                    payload.optString("cb", "")
            );
            if (claims.nonce().isBlank()) {
                return null;
            }
            long now = Instant.now().getEpochSecond();
            USED_NONCES.entrySet().removeIf(entry -> entry.getValue() <= now);
            return USED_NONCES.putIfAbsent(claims.nonce(), claims.expiresAt()) == null ? claims : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static byte[] sign(String payloadB64, String secret) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALG);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC_ALG));
            return mac.doFinal(payloadB64.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("Unable to sign proxy token", e);
        }
    }

    private static String randomNonce() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return B64.encodeToString(bytes);
    }
}