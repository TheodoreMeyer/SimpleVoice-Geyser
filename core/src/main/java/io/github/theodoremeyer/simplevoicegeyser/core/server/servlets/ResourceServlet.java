package io.github.theodoremeyer.simplevoicegeyser.core.server.servlets;

import io.github.theodoremeyer.simplevoicegeyser.common.http.StaticResourceSupport;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.io.InputStream;

/**
 * Servlet responsible for serving static resources packaged inside the plugin JAR.
 */
public final class ResourceServlet extends HttpServlet {

    /**
     * Holds an instance of {@link FileManager} to manage resource extraction and access.
     */
    private final FileManager fileManager;

    /**
     * Create the servlet
     */
    public ResourceServlet() {
        this.fileManager = new FileManager();
        fileManager.extractAssets();
    }

    /**
     * Handles HTTP GET requests and serves the requested static resource.
     * @param req  the HTTP request
     * @param resp the HTTP response
     * @throws IOException if the resource cannot be read or written
     */
    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {

        String path = req.getPathInfo();

        // Root / legacy /def → flattened default UI at web/index.html
        if (path == null || path.equals("/") || path.equals("/index.html")
                || path.equals("/def") || path.equals("/def/")
                || path.equals("/def/index.html")) {
            path = "/index.html";
        }

        // Prevent directory traversal attacks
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