package io.github.theodoremeyer.simplevoicegeyser.velocity.proxy;

import io.github.theodoremeyer.simplevoicegeyser.common.http.StaticResourceSupport;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.io.InputStream;

/**
 * Serves the proxy web client from {@code plugins/.../web} (with jar fallback).
 */
public final class ResourceServlet extends HttpServlet {

    private final ProxyWebFileManager fileManager;

    public ResourceServlet(ProxyWebFileManager fileManager) {
        this.fileManager = fileManager;
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String path = req.getPathInfo();
        if (path == null || path.equals("/") || path.equals("/index.html")
                || path.equals("/def") || path.equals("/def/")
                || path.equals("/def/index.html")) {
            path = "/index.html";
        }
        if (path.contains("..") || path.contains("\\")) {
            resp.sendError(HttpServletResponse.SC_FORBIDDEN);
            return;
        }

        try (InputStream in = fileManager.getResourceStream(path)) {
            if (in == null) {
                resp.sendError(HttpServletResponse.SC_NOT_FOUND);
                return;
            }
            String mime = getServletContext().getMimeType(path);
            if (mime == null) {
                mime = "application/octet-stream";
            }
            resp.setContentType(mime);
            byte[] content = in.readAllBytes();
            StaticResourceSupport.serveWithValidation(req, resp, path, content);
        }
    }
}
