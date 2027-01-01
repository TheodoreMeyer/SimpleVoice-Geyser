package io.github.theodoremeyer.simplevoicegeyser.velocity.proxy;

import io.github.theodoremeyer.simplevoicegeyser.common.auth.AuthMode;
import io.github.theodoremeyer.simplevoicegeyser.common.auth.AuthTokens;
import io.github.theodoremeyer.simplevoicegeyser.velocity.VelocityPlugin;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;

public final class ProxyAuthServlet extends HttpServlet {
    private static final int MAX_BODY_BYTES = 4096;

    private final VelocityPlugin plugin;

    public ProxyAuthServlet(VelocityPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        byte[] raw = req.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
        if (raw.length > MAX_BODY_BYTES) {
            reply(resp, HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE, false, "Request too large.", null, null, null);
            return;
        }

        JSONObject body;
        try {
            body = new JSONObject(new String(raw, StandardCharsets.UTF_8));
        } catch (Exception e) {
            reply(resp, HttpServletResponse.SC_BAD_REQUEST, false, "Malformed request.", null, null, null);
            return;
        }

        JSONObject clientType = body.optJSONObject("clientType");
        if (clientType == null) {
            reply(resp, HttpServletResponse.SC_BAD_REQUEST, false, "Invalid client information.", null, null, null);
            return;
        }

        AuthMode mode = plugin.authMode();
        String username = body.optString("username", "").trim();
        UUID uuid = null;
        String newToken = null;

        if (mode.token()) {
            String token = body.optString("token", "");
            AuthTokens.Session session = token.isEmpty() ? null : plugin.getAuthTokens().validate(token);
            AuthTokens.Issued issued = token.isEmpty() ? plugin.getAuthTokens().redeemCode(body.optString("code", "")) : null;
            if (session != null || issued != null) {
                uuid = session != null ? session.uuid() : issued.uuid();
                username = session != null ? session.username() : issued.username();
                newToken = issued == null ? null : issued.token();
            } else if (!mode.password() || !token.isEmpty()) {
                reply(resp, HttpServletResponse.SC_UNAUTHORIZED, false,
                        "Access Denied: Invalid or expired login. Run /svg token new in game to get a new code.",
                        null, null, null);
                return;
            }
        }

        if (uuid == null) {
            if (username.isEmpty()) {
                reply(resp, HttpServletResponse.SC_UNAUTHORIZED, false, "Username required.", null, null, null);
                return;
            }
            String authKey = username.toLowerCase(Locale.ROOT);
            if (!plugin.getAuthRateLimiter().allow(authKey)) {
                reply(resp, HttpServletResponse.SC_UNAUTHORIZED, false, mode.token()
                        ? "Too many failed login attempts. Try again later."
                        : "Too many failed login attempts. Reset your password in-game with /svg pswd [password].",
                        null, null, null);
                return;
            }
            if (!plugin.getPasswordStore().validatePassword(username, body.optString("password", ""))) {
                plugin.getAuthRateLimiter().recordFailure(authKey);
                reply(resp, HttpServletResponse.SC_UNAUTHORIZED, false,
                        "Access Denied: Invalid username or password.", null, null, null);
                return;
            }
            uuid = plugin.getPasswordStore().getUUID(username);
            plugin.getAuthRateLimiter().reset(authKey);
        }

        String ticket = plugin.createBrowserTicket(
                uuid,
                username,
                clientType.optString("type", ""),
                clientType.optString("serverVersion", ""),
                clientType.optString("serverBuild", "")
        );
        reply(resp, HttpServletResponse.SC_OK, true, null, ticket, newToken, username);
    }

    private static void reply(HttpServletResponse resp, int status, boolean ok, String message,
                              String ticket, String token, String username) throws IOException {
        JSONObject json = new JSONObject().put("ok", ok);
        if (message != null) {
            json.put("message", message);
        }
        if (ticket != null) {
            json.put("ticket", ticket);
        }
        if (token != null) {
            json.put("token", token);
        }
        if (username != null) {
            json.put("username", username);
        }

        byte[] out = json.toString().getBytes(StandardCharsets.UTF_8);
        resp.setStatus(status);
        resp.setContentType("application/json; charset=UTF-8");
        resp.setHeader("Cache-Control", "no-store");
        resp.setContentLength(out.length);
        resp.getOutputStream().write(out);
    }
}
