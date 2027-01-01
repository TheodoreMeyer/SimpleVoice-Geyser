package io.github.theodoremeyer.simplevoicegeyser.common.http;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.security.MessageDigest;

/**
 * Shared response headers and body writing for static web assets.
 */
public final class StaticResourceSupport {

    private StaticResourceSupport() {}

    /**
     * Writes {@code content} to the response after applying cache / ETag rules
     * matching core and Velocity {@code ResourceServlet} behavior.
     *
     * @param req     incoming HTTP request
     * @param resp    outgoing HTTP response
     * @param path    normalized resource path (used to detect HTML / manifest)
     * @param content resource bytes
     */
    public static void serveWithValidation(
            HttpServletRequest req,
            HttpServletResponse resp,
            String path,
            byte[] content
    ) throws IOException {
        if (path.endsWith(".html") || path.endsWith("manifest.json")) {
            resp.setHeader("Cache-Control", "no-cache");
        } else {
            try {
                String etag = '\"' + java.util.HexFormat.of().formatHex(
                        MessageDigest.getInstance("SHA-256").digest(content)
                ) + '\"';
                resp.setHeader("Cache-Control", "no-cache");
                resp.setHeader("ETag", etag);
                if (etag.equals(req.getHeader("If-None-Match"))) {
                    resp.setStatus(HttpServletResponse.SC_NOT_MODIFIED);
                    return;
                }
            } catch (java.security.NoSuchAlgorithmException e) {
                throw new IOException("SHA-256 is unavailable", e);
            }
        }
        resp.getOutputStream().write(content);
    }
}