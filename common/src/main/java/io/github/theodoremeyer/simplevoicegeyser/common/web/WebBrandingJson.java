package io.github.theodoremeyer.simplevoicegeyser.common.web;

import io.github.theodoremeyer.simplevoicegeyser.common.auth.AuthMode;
import org.json.JSONObject;

/**
 * Builds the public {@code /svg-web-config.json} payload shared by core and Velocity.
 */
public final class WebBrandingJson {

    /**
     * Raw settings before wire normalization.
     *
     * @param defaultLanguage         configured default locale
     * @param serverName              display name for the join page
     * @param tagline                 optional subtitle
     * @param joinTimeoutSeconds      Minecraft join wait timeout
     * @param defaultTheme            {@code light} or {@code dark}
     * @param floodgateUsernamePrefix Bedrock username prefix
     * @param authType                {@code password}, {@code token} or {@code both}
     */
    public record Settings(
            String defaultLanguage,
            String serverName,
            String tagline,
            int joinTimeoutSeconds,
            String defaultTheme,
            String floodgateUsernamePrefix,
            String authType
    ) {}

    private WebBrandingJson() {}

    /**
     * Produce the JSON object exposed at {@code /svg-web-config.json}.
     */
    public static JSONObject toJson(Settings settings) {
        String defaultLanguage = settings.defaultLanguage();
        if (defaultLanguage == null || defaultLanguage.isBlank()) {
            defaultLanguage = "en";
        } else {
            defaultLanguage = defaultLanguage.trim().toLowerCase();
        }

        String serverName = settings.serverName();
        if (serverName == null || serverName.isBlank()) {
            serverName = "Simple Voice Chat";
        } else {
            serverName = serverName.trim();
        }

        String tagline = settings.tagline();
        if (tagline == null) {
            tagline = "";
        } else {
            tagline = tagline.trim();
        }

        int joinTimeoutSeconds = Math.max(1, settings.joinTimeoutSeconds());

        String defaultTheme = settings.defaultTheme();
        if (defaultTheme == null || defaultTheme.isBlank()) {
            defaultTheme = "light";
        } else {
            defaultTheme = defaultTheme.trim().toLowerCase();
            if (!"light".equals(defaultTheme) && !"dark".equals(defaultTheme)) {
                defaultTheme = "light";
            }
        }

        String floodgate = settings.floodgateUsernamePrefix();
        if (floodgate == null) {
            floodgate = ".";
        }

        JSONObject json = new JSONObject();
        json.put("defaultLanguage", defaultLanguage);
        json.put("serverName", serverName);
        json.put("tagline", tagline);
        json.put("joinTimeoutSeconds", joinTimeoutSeconds);
        json.put("defaultTheme", defaultTheme);
        json.put("floodgateUsernamePrefix", floodgate);
        json.put("authType", AuthMode.of(settings.authType()).wire());
        return json;
    }
}
