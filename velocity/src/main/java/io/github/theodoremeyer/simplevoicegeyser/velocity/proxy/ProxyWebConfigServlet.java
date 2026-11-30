package io.github.theodoremeyer.simplevoicegeyser.velocity.proxy;

import io.github.theodoremeyer.simplevoicegeyser.velocity.VelocityPlugin;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Exposes public web branding / join-timeout settings to the browser UI
 * (parity with core {@code /svg-web-config.json}).
 */
public final class ProxyWebConfigServlet extends HttpServlet {

    private final VelocityPlugin plugin;

    public ProxyWebConfigServlet(VelocityPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        JSONObject json = new JSONObject();
        json.put("defaultLanguage", plugin.getWebDefaultLanguage());
        json.put("serverName", plugin.getWebServerName());
        json.put("tagline", plugin.getWebTagline());
        json.put("joinTimeoutSeconds", plugin.getJoinTimeoutSeconds());
        json.put("showContributors", plugin.isShowContributors());
        json.put("defaultTheme", plugin.getWebDefaultTheme());
        json.put("floodgateUsernamePrefix", plugin.getFloodgateUsernamePrefix());

        byte[] body = json.toString().getBytes(StandardCharsets.UTF_8);
        resp.setStatus(HttpServletResponse.SC_OK);
        resp.setCharacterEncoding(StandardCharsets.UTF_8.name());
        resp.setContentType("application/json; charset=UTF-8");
        resp.setHeader("Cache-Control", "no-cache");
        resp.setContentLength(body.length);
        resp.getOutputStream().write(body);
    }
}
