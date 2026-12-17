package io.github.theodoremeyer.simplevoicegeyser.velocity.proxy;

import io.github.theodoremeyer.simplevoicegeyser.common.auth.LoginSubprotocol;
import io.github.theodoremeyer.simplevoicegeyser.common.auth.ProxyAuthToken;
import io.github.theodoremeyer.simplevoicegeyser.velocity.VelocityPlugin;
import org.eclipse.jetty.server.*;
import org.eclipse.jetty.servlet.ServletContextHandler;
import org.eclipse.jetty.servlet.ServletHolder;
import org.eclipse.jetty.util.ssl.SslContextFactory;
import org.eclipse.jetty.websocket.server.JettyServerUpgradeRequest;
import org.eclipse.jetty.websocket.server.JettyServerUpgradeResponse;
import org.eclipse.jetty.websocket.server.config.JettyWebSocketServletContainerInitializer;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Embedded Jetty server that hosts the proxy's web frontend: static web client
 * resources and the {@code /ws} WebSocket endpoint browsers connect to.
 * Optionally serves HTTPS using a PEM certificate/key pair from disk.
 */
public final class ProxyJettyServer {

    private final Server server;
    private final Duration idleTimeout;

    /**
     * Create the server connector without starting it.
     *
     * @param host        address to bind to (e.g. {@code 0.0.0.0})
     * @param port        port to listen on
     * @param idleTimeout how long an open connection may stay idle before being dropped
     * @param certificate X.509 PEM certificate file for TLS, or {@code null} to serve plain HTTP
     * @param key         unencrypted PKCS#8 PEM private key matching the certificate, or {@code null}
     * @throws Exception if reading or parsing the TLS files fails
     */
    public ProxyJettyServer(String host, int port, Duration idleTimeout, File certificate, File key) throws Exception {
        this.server = new Server();
        this.idleTimeout = idleTimeout;

        ServerConnector connector;
        if (certificate != null && key != null) {
            SslContextFactory.Server ssl = new SslContextFactory.Server();
            char[] password = UUID.randomUUID().toString().toCharArray();
            KeyStore keyStore = createKeyStore(certificate, key, password);
            ssl.setKeyStore(keyStore);
            ssl.setKeyStorePassword(new String(password));
            HttpConfiguration https = new HttpConfiguration();
            https.addCustomizer(new org.eclipse.jetty.server.SecureRequestCustomizer());
            connector = new ServerConnector(server, new SslConnectionFactory(ssl, "http/1.1"),
                    new HttpConnectionFactory(https));
        } else {
            connector = new ServerConnector(server);
        }
        connector.setHost(host);
        connector.setPort(port);
        connector.setIdleTimeout(idleTimeout.toMillis());

        server.addConnector(connector);
    }

    private static KeyStore createKeyStore(File certificate, File key, char[] password) throws Exception {
        CertificateFactory factory = CertificateFactory.getInstance("X.509");
        X509Certificate[] chain;
        try (var input = java.nio.file.Files.newInputStream(certificate.toPath())) {
            chain = factory.generateCertificates(input).stream()
                    .map(value -> (X509Certificate) value)
                    .toArray(X509Certificate[]::new);
        }
        if (chain.length == 0) throw new IllegalArgumentException("Certificate file contains no X.509 certificates");
        String pem = java.nio.file.Files.readString(key.toPath(), StandardCharsets.US_ASCII);
        Matcher matcher = Pattern.compile("-----BEGIN PRIVATE KEY-----(.*?)-----END PRIVATE KEY-----", Pattern.DOTALL).matcher(pem);
        if (!matcher.find()) {
            throw new IllegalArgumentException("Private key must be an unencrypted PKCS#8 PEM key");
        }
        byte[] encoded = Base64.getMimeDecoder().decode(matcher.group(1));
        PrivateKey privateKey = KeyFactory.getInstance(chain[0].getPublicKey().getAlgorithm())
                .generatePrivate(new PKCS8EncodedKeySpec(encoded));
        KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
        store.load(null, password);
        store.setKeyEntry("proxy", privateKey, password, chain);
        return store;
    }

    /**
     * Register the static resource servlet and the {@code /ws} WebSocket handler,
     * then start accepting connections.
     *
     * @param plugin the plugin instance handed to new {@link ProxyWebSocket} sessions
     * @throws Exception if Jetty fails to start
     */
    public void start(VelocityPlugin plugin) throws Exception {
        ServletContextHandler context = new ServletContextHandler();
        context.setContextPath("/");
        server.setHandler(context);

        ProxyWebFileManager webFiles = plugin.getWebFileManager();
        if (webFiles != null) {
            webFiles.extractAssets();
        }

        context.addServlet(new ServletHolder(new PlayerStateServlet(plugin)), "/api/player-state");
        context.addServlet(new ServletHolder(new ProxyWebConfigServlet(plugin)), "/svg-web-config.json");
        context.addServlet(new ServletHolder(new ProxyAuthServlet(plugin)), "/auth");
        context.addServlet(new ServletHolder(new ResourceServlet(webFiles)), "/*");

        JettyWebSocketServletContainerInitializer.configure(context, (servletContext, wsContainer) -> {
            wsContainer.addMapping("/ws", (req, resp) -> upgrade(plugin, req, resp));
            wsContainer.setIdleTimeout(idleTimeout);
        });

        server.start();
    }

    public static ProxyWebSocket upgrade(VelocityPlugin plugin, JettyServerUpgradeRequest req,
                                         JettyServerUpgradeResponse resp) {
        ProxyAuthToken.Claims claims = plugin.redeemBrowserTicket(
                LoginSubprotocol.ticketFrom(req.getSubProtocols()));
        if (claims == null) {
            try {
                resp.sendForbidden("Login ticket missing, invalid or expired.");
            } catch (IOException ignored) {
                // client already gone
            }
            return null;
        }
        // Echo only the fixed label so the ticket never appears in the response.
        resp.setAcceptedSubProtocol(LoginSubprotocol.LABEL);
        return new ProxyWebSocket(plugin, claims);
    }

    /**
     * Stop the server and disconnect all clients.
     *
     * @throws Exception if Jetty fails to stop cleanly
     */
    public void stop() throws Exception {
        server.stop();
    }

    /**
     * @return {@code true} when Jetty has started and is accepting connections
     */
    public boolean isRunning() {
        return server.isRunning() && server.isStarted();
    }

    /**
     * @return host:port of the first connector, or {@code unknown} if none
     */
    public String listenAddress() {
        Connector[] connectors = server.getConnectors();
        if (connectors == null || connectors.length == 0) {
            return "unknown";
        }
        Connector connector = connectors[0];
        if (connector instanceof ServerConnector serverConnector) {
            String host = serverConnector.getHost();
            if (host == null || host.isBlank()) {
                host = "0.0.0.0";
            }
            return host + ":" + serverConnector.getLocalPort();
        }
        return connector.getName() != null ? connector.getName() : "unknown";
    }
}
