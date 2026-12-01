package io.github.theodoremeyer.simplevoicegeyser.core.server.servlets;

import io.github.theodoremeyer.simplevoicegeyser.common.web.WebBrandingJson;
import io.github.theodoremeyer.simplevoicegeyser.core.SvgCore;
import io.github.theodoremeyer.simplevoicegeyser.core.geyser.GeyserHook;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Exposes public web branding / default language settings to the browser UI.
 */
public final class WebConfigServlet extends HttpServlet {

    /** Default servlet constructor for Jetty. */
    public WebConfigServlet() {}

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        JSONObject json = WebBrandingJson.toJson(new WebBrandingJson.Settings(
                SvgCore.getConfig().WEB_DEFAULT_LANGUAGE.get(),
                SvgCore.getConfig().WEB_SERVER_NAME.get(),
                SvgCore.getConfig().WEB_TAGLINE.get(),
                SvgCore.getConfig().VC_TIMEOUT.get(),
                Boolean.TRUE.equals(SvgCore.getConfig().WEB_SHOW_CONTRIBUTORS.get()),
                SvgCore.getConfig().WEB_DEFAULT_THEME.get(),
                GeyserHook.getFloodgateUsernamePrefix()
        ));

        byte[] body = json.toString().getBytes(StandardCharsets.UTF_8);
        resp.setStatus(HttpServletResponse.SC_OK);
        resp.setCharacterEncoding(StandardCharsets.UTF_8.name());
        resp.setContentType("application/json; charset=UTF-8");
        resp.setHeader("Cache-Control", "no-cache");
        resp.setContentLength(body.length);
        resp.getOutputStream().write(body);
    }
}