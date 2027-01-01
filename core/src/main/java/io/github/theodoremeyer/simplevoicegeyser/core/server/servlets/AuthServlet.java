package io.github.theodoremeyer.simplevoicegeyser.core.server.servlets;

import io.github.theodoremeyer.simplevoicegeyser.core.server.connection.auth.ConnectionAuthenticator;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

public final class AuthServlet extends HttpServlet {

    private static final int MAX_BODY_BYTES = 4096;

    public AuthServlet() {}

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

        ConnectionAuthenticator.Login login = JettyWebSocket.AUTHENTICATOR.login(
                body.optString("username", ""),
                body.optString("password", ""),
                body.optString("code", ""),
                body.optString("token", "")
        );
        if (!login.auth().success()) {
            reply(resp, HttpServletResponse.SC_UNAUTHORIZED, false, login.auth().message(), null, null, null);
            return;
        }

        String ticket = JettyWebSocket.AUTHENTICATOR.issueTicket(
                login.auth().uuid(),
                login.username(),
                clientType.optString("type", ""),
                clientType.optString("serverVersion", ""),
                clientType.optString("serverBuild", "")
        );
        reply(resp, HttpServletResponse.SC_OK, true, null, ticket, login.token(), login.username());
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
