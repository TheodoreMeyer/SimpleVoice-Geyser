package io.github.theodoremeyer.simplevoicegeyser.core.api.sender;

import java.net.URI;
import java.util.Locale;

public final class SkinTexture {
    private SkinTexture() {}

    public static String fromUrl(String value) {
        if (value == null) return null;
        try {
            URI uri = URI.create(value);
            if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                    || !"textures.minecraft.net".equalsIgnoreCase(uri.getHost())
                    || uri.getPort() != -1 || uri.getUserInfo() != null
                    || uri.getQuery() != null || uri.getFragment() != null) return null;
            String path = uri.getRawPath();
            if (path == null || !path.matches("/texture/[0-9a-fA-F]{1,64}")) return null;
            return path.substring("/texture/".length()).toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
