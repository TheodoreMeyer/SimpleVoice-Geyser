package io.github.theodoremeyer.simplevoicegeyser.core.server;

import io.github.theodoremeyer.simplevoicegeyser.common.auth.LoginSubprotocol;
import io.github.theodoremeyer.simplevoicegeyser.core.SvgCore;
import io.github.theodoremeyer.simplevoicegeyser.core.server.connection.auth.ConnectionAuthenticator;
import io.github.theodoremeyer.simplevoicegeyser.core.server.servlets.AuthServlet;
import io.github.theodoremeyer.simplevoicegeyser.core.server.servlets.JettyWebSocket;
import io.github.theodoremeyer.simplevoicegeyser.core.server.servlets.ResourceServlet;
import io.github.theodoremeyer.simplevoicegeyser.core.server.servlets.WebConfigServlet;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.servlet.ServletContextHandler;
import org.eclipse.jetty.servlet.ServletHolder;
import org.eclipse.jetty.websocket.server.JettyServerUpgradeRequest;
import org.eclipse.jetty.websocket.server.JettyServerUpgradeResponse;
import org.eclipse.jetty.websocket.server.config.JettyWebSocketServletContainerInitializer;

import java.io.IOException;
import java.time.Duration;

/**
 * Starts and Stops the Jetty server for SVG.
 * May be moved to a new thread.
 */
public final class JettyServer {

    /**
     * The Server
     */
    private final Server server;

    /**
     * Idle Timeout
     */
    private final Duration idleTimeout;

    /**
     * set server port
     * @param host the host address to bind the server to.
     * @param port port to run server on
     */
    public JettyServer(String host, int port) {
        this.server = new Server();

        double idleTimeoutMinutes = SvgCore.getConfig().IDLE_TIMEOUT.get();

        idleTimeoutMinutes = Math.clamp(idleTimeoutMinutes, 0.5, 10.0);

        SvgCore.getLogger().info("Idle timeout: " + idleTimeoutMinutes + " minutes.");

        this.idleTimeout = Duration.ofSeconds(
                Math.round(idleTimeoutMinutes * 60)
        );

        ServerConnector connector = new ServerConnector(server);
        connector.setHost(host);
        connector.setPort(port);
        connector.setIdleTimeout(idleTimeout.toMillis());

        server.addConnector(connector);
        SvgCore.getLogger().info("Started on: " + connector.getDefaultProtocol() + " " + connector.getHost() + ":" + connector.getPort());
    }

    /**
     * starts Jetty server
     * @throws Exception start server error
     */
    public void start() throws Exception {
        ServletContextHandler context = new ServletContextHandler();
        context.setContextPath(SvgCore.getConfig().CONTEXT_PATH.get());
        server.setHandler(context);

        if (!SvgCore.getConfig().PROXY_ENABLED.get()) {

            // Serve all static resources from /web
            context.addServlet(new ServletHolder(new ResourceServlet()), "/*");
        }

        // Public web branding / default language (must be before catch-all /*)
        context.addServlet(new ServletHolder(new WebConfigServlet()), "/svg-web-config.json");
        context.addServlet(new ServletHolder(new AuthServlet()), "/auth");

        // Register WebSocket at /ws
        JettyWebSocketServletContainerInitializer.configure(context, (servletContext, wsContainer) -> {
            wsContainer.addMapping("/ws", JettyServer::upgrade);
            wsContainer.setIdleTimeout(idleTimeout);
        });

        server.start();
    }

    public static JettyWebSocket upgrade(JettyServerUpgradeRequest req, JettyServerUpgradeResponse resp) {
        ConnectionAuthenticator.Redeemed ticket = JettyWebSocket.AUTHENTICATOR.redeemTicket(
                LoginSubprotocol.ticketFrom(req.getSubProtocols()));
        if (ticket == null) {
            try {
                resp.sendForbidden("Login ticket missing, invalid or expired.");
            } catch (IOException ignored) {
                // client already gone
            }
            return null;
        }
        // Echo only the fixed label so the ticket never appears in the response.
        resp.setAcceptedSubProtocol(LoginSubprotocol.LABEL);
        return new JettyWebSocket(ticket);
    }

    /**
     * Stops Jetty Server
     * @throws Exception stop error
     */
    public void stop() throws Exception {
        server.stop();
    }
}
