package io.github.theodoremeyer.simplevoicegeyser.velocity;

import com.google.inject.Inject;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.player.ServerConnectedEvent;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.Dependency;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import io.github.theodoremeyer.simplevoicegeyser.common.auth.AuthRateLimiter;
import io.github.theodoremeyer.simplevoicegeyser.common.auth.AuthTokens;
import io.github.theodoremeyer.simplevoicegeyser.common.auth.ProxyAuthToken;
import io.github.theodoremeyer.simplevoicegeyser.velocity.geyser.GeyserForms;
import io.github.theodoremeyer.simplevoicegeyser.velocity.impl.data.ProxyDataFolders;
import io.github.theodoremeyer.simplevoicegeyser.velocity.impl.data.ProxyPasswordStore;
import io.github.theodoremeyer.simplevoicegeyser.velocity.impl.data.VelocityConfigFile;
import io.github.theodoremeyer.simplevoicegeyser.velocity.proxy.ProxyJettyServer;
import io.github.theodoremeyer.simplevoicegeyser.velocity.proxy.ProxySessionManager;
import io.github.theodoremeyer.simplevoicegeyser.velocity.proxy.ProxyWebFileManager;
import io.github.theodoremeyer.simplevoicegeyser.velocity.proxy.ProxyWebSocket;
import org.json.JSONObject;
import org.slf4j.Logger;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * Velocity plugin entry point for the SimpleVoice-Geyser proxy frontend.
 * <p>
 * Hosts a web server browsers connect to, tracks authenticated browser
 * sessions per player via {@link ProxySessionManager}, and moves each session to
 * the backend matching the player's current Velocity server. Also registers
 * the {@code /svg} command used to set web client passwords.
 */
@Plugin(
        id = "svg",
        name = "SimpleVoice-Geyser",
        description = "Proxy frontend for Simple Voice Geyser.",
        authors = {"TheodoreMeyer", "Pbarrera813"},
        version = "0.1.5",
        url = "https://modrinth.com/plugin/simplevoice-geyser",
        dependencies = {
                @Dependency(id = "geyser", optional = true)
        }
)
public final class VelocityPlugin {

    private final ProxyServer server;
    private final Logger logger;
    private final Path injectedDataDirectory;

    private Path dataDirectory;
    private ProxySessionManager sessionManager;
    private AuthRateLimiter authRateLimiter;

    private static final Duration BROWSER_TICKET_TTL = Duration.ofSeconds(60);

    private final String browserTicketKey = newTicketKey();
    private VelocityConfigFile configFile;
    private ProxyPasswordStore passwordStore;
    private AuthTokens authTokens;
    private ProxyJettyServer webServer;
    private ProxyWebFileManager webFileManager;
    private GeyserForms geyserForms;
    private ScheduledExecutorService scheduler;
    /** Browser sessions waiting for the player to appear on a backend. */
    private final ConcurrentHashMap<UUID, ProxyWebSocket> pendingJoins = new ConcurrentHashMap<>();

    /**
     * Create the plugin container; dependencies are provided by Velocity's
     * injection framework.
     *
     * @param server        Velocity proxy server instance
     * @param logger        SLF4J logger scoped to this plugin
     * @param dataDirectory plugin data directory (created on initialize)
     */
    @Inject
    public VelocityPlugin(ProxyServer server, Logger logger, @DataDirectory Path dataDirectory) {
        this.server = server;
        this.logger = logger;
        this.injectedDataDirectory = dataDirectory;
    }

    /**
     * Initialize the plugin on proxy startup: load config, register commands,
     * and start the web frontend.
     *
     * @param event proxy initialization event
     */
    @Subscribe
    public void onProxyInitialize(ProxyInitializeEvent event) {
        this.dataDirectory = ProxyDataFolders.resolve(injectedDataDirectory, logger);
        File dataDir = dataDirectory.toFile();
        if (!dataDir.exists()) {
            dataDir.mkdirs();
        }

        this.configFile = new VelocityConfigFile(dataDir);
        ensureProxyDefaults();
        this.webFileManager = new ProxyWebFileManager(dataDir, BuildInfo.BUILD_ID, logger);
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "svg-velocity-pending-join");
            thread.setDaemon(true);
            return thread;
        });
        this.passwordStore = new ProxyPasswordStore(dataDir, logger, this::getFloodgateUsernamePrefix);
        this.authTokens = new AuthTokens(
                new File(dataDir, "auth-tokens.json"),
                () -> Duration.ofDays(Math.max(1, configFile.getInt("proxy.security.token-lifetime-days", 7)))
        );
        this.sessionManager = new ProxySessionManager(this);

        // Register Geyser forms if Geyser is present.
        this.geyserForms = new GeyserForms(this);

        int maxFailures = configFile.getInt("proxy.security.max-auth-failures", 5);
        int failureDuration = configFile.getInt("proxy.security.auth-fail-duration", 3);
        int lockDuration = configFile.getInt("proxy.security.auth-lock-duration", 8);
        this.authRateLimiter = new AuthRateLimiter(
                maxFailures,
                Duration.ofMinutes(failureDuration),
                Duration.ofMinutes(lockDuration),
                msg -> logger.warn(msg)
        );

        // Event intercept only — do not register a Velocity CommandManager command for /svg.
        // Registering one blocks backend /svg handling and tab-complete through the proxy.
        server.getEventManager().register(this, new VelocityCommand(this, passwordStore, geyserForms));

        try {
            int port = configFile.getInt("proxy.port", 8080);
            String host = configFile.getString("proxy.bind-address", "0.0.0.0");
            startWebFrontend();
            logger.info("[Proxy] Web frontend listening on {}:{} (NPM upstream must match this port)", host, port);
        } catch (Exception e) {
            logger.error(
                    "[Proxy] Failed to start web frontend — website will 502 until this is fixed. "
                            + "Check proxy.port in {} (NPM is unchanged; SVG must listen on the same port).",
                    new File(dataDirectory.toFile(), "config.yml").getAbsolutePath(),
                    e
            );
        }
    }

    /**
     * Reload {@code config.yml} from disk. {@code clients.*}, branding, secrets and
     * timeouts apply immediately. Jetty is only restarted when bind/port/ssl change
     * <em>or</em> when the web server is not actually running (failed boot / dead
     * connector). Avoids needless 502s from stopping the site on every config tweak,
     * while still recovering a down frontend without a full Velocity restart.
     */
    public synchronized ReloadResult reloadProxy() {
        try {
            String oldHost = configFile.getString("proxy.bind-address", "0.0.0.0");
            int oldPort = configFile.getInt("proxy.port", 8080);
            String oldSsl = configFile.getString("ssl.type", "none");
            String oldCert = configFile.getString("ssl.file.cert", "ssl/cert.pem");
            String oldKey = configFile.getString("ssl.file.key", "ssl/key.pem");

            File configPath = new File(dataDirectory.toFile(), "config.yml");
            logger.info("[Proxy] Reloading config from {}", configPath.getAbsolutePath());
            warnIfLegacyConfigAlsoPresent();

            configFile.reload();
            ensureProxyDefaults();
            rebuildAuthRateLimiter();

            if (webFileManager != null) {
                webFileManager.extractAssets();
            }

            String newHost = configFile.getString("proxy.bind-address", "0.0.0.0");
            int newPort = configFile.getInt("proxy.port", 8080);
            String newSsl = configFile.getString("ssl.type", "none");
            String newCert = configFile.getString("ssl.file.cert", "ssl/cert.pem");
            String newKey = configFile.getString("ssl.file.key", "ssl/key.pem");

            boolean webDown = webServer == null || !webServer.isRunning();
            boolean networkChanged = !oldHost.equals(newHost)
                    || oldPort != newPort
                    || !oldSsl.equalsIgnoreCase(newSsl)
                    || !oldCert.equals(newCert)
                    || !oldKey.equals(newKey);
            boolean needsWebRestart = webDown || networkChanged;

            String listenSummary = newHost + ":" + newPort;
            if (!configFile.has("proxy.port")) {
                logger.error(
                        "[Proxy] config.yml has no proxy.port — defaulting to {}. "
                                + "NPM will 502 if it still targets another allocation port.",
                        newPort
                );
            } else {
                logger.info("[Proxy] Config proxy.port={} bind-address={} (NPM upstream must match)", newPort, newHost);
            }

            if (!needsWebRestart) {
                String actual = webServer.listenAddress();
                logger.info(
                        "[Proxy] Config reloaded (clients/web/secrets apply live; web still on {} / actual {})",
                        listenSummary,
                        actual
                );
                return new ReloadResult(false, "Web server left running on " + actual
                        + " (config " + listenSummary + ") — clients/branding/secret already apply.");
            }

            if (webDown && !networkChanged) {
                logger.warn(
                        "[Proxy] Web frontend was down — forcing Jetty (re)start on {} without Velocity restart",
                        listenSummary
                );
            }

            boolean webRestarted = restartWebFrontend();
            String actual = webServer != null && webServer.isRunning() ? webServer.listenAddress() : "down";
            logger.info(
                    "[Proxy] Config reloaded (webRestarted={}, configListen={}, actual={})",
                    webRestarted,
                    listenSummary,
                    actual
            );
            return new ReloadResult(
                    webRestarted,
                    webRestarted
                            ? "Web server now listening on " + actual + " (config " + listenSummary + ")"
                            : "Web restart failed — check console; Velocity restart may be needed."
            );
        } catch (Exception e) {
            logger.error("[Proxy] Reload failed", e);
            return new ReloadResult(false, e.getMessage());
        }
    }

    public record ReloadResult(boolean webRestarted, String message) {}

    private void rebuildAuthRateLimiter() {
        int maxFailures = configFile.getInt("proxy.security.max-auth-failures", 5);
        int failureDuration = configFile.getInt("proxy.security.auth-fail-duration", 3);
        int lockDuration = configFile.getInt("proxy.security.auth-lock-duration", 8);
        AuthRateLimiter previous = this.authRateLimiter;
        AuthRateLimiter next = new AuthRateLimiter(
                maxFailures,
                Duration.ofMinutes(failureDuration),
                Duration.ofMinutes(lockDuration),
                msg -> logger.warn(msg)
        );
        next.importActiveEntries(previous);
        this.authRateLimiter = next;
    }

    private void startWebFrontend() throws Exception {
        int port = configFile.getInt("proxy.port", 8080);
        String host = configFile.getString("proxy.bind-address", "0.0.0.0");
        Duration idleTimeout = Duration.ofMinutes(2);

        File certificate = null;
        File key = null;
        if ("file".equalsIgnoreCase(configFile.getString("ssl.type", "none"))) {
            certificate = resolveConfigPath(configFile.getString("ssl.file.cert", "ssl/cert.pem"));
            key = resolveConfigPath(configFile.getString("ssl.file.key", "ssl/key.pem"));
        }
        // Only publish webServer after a successful start. Assigning earlier left a
        // non-null dead instance so svg reload skipped Jetty and NPM kept 502'ing.
        ProxyJettyServer next = new ProxyJettyServer(host, port, idleTimeout, certificate, key);
        next.start(this);
        this.webServer = next;
        logger.info("[Proxy] Web frontend started on {} (requested {}:{})", next.listenAddress(), host, port);
        logger.info("[Proxy] Serving web client build {}", BuildInfo.BUILD_ID);
    }

    private boolean restartWebFrontend() {
        ProxyJettyServer previous = webServer;
        webServer = null;
        try {
            if (previous != null) {
                try {
                    previous.stop();
                } catch (Exception stopError) {
                    logger.warn("[Proxy] Error while stopping previous web frontend (continuing restart)", stopError);
                }
                // Give the OS a moment to release the listen port after stop().
                try {
                    Thread.sleep(250L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
            startWebFrontend();
            return webServer != null && webServer.isRunning();
        } catch (Exception e) {
            logger.error("[Proxy] Failed to restart web frontend after reload", e);
            // Best-effort: bring the site back so NPM does not keep returning 502.
            try {
                startWebFrontend();
                logger.warn("[Proxy] Web frontend recovered after failed restart attempt");
                return webServer != null && webServer.isRunning();
            } catch (Exception recovery) {
                logger.error("[Proxy] Web frontend recovery also failed — site is down until Velocity restart", recovery);
                webServer = null;
                return false;
            }
        }
    }

    /**
     * Move a player's authenticated browser session to the backend matching
     * the server they just connected to.
     *
     * @param event server connection event
     */
    @Subscribe
    public void onServerConnected(ServerConnectedEvent event) {
        Player player = event.getPlayer();
        ProxyWebSocket pending = pendingJoins.get(player.getUniqueId());
        if (pending != null) {
            pending.onPlayerReady(player);
        }
        if (sessionManager != null) {
            sessionManager.onServerConnected(event);
        }
    }

    public void registerPendingJoin(UUID uuid, ProxyWebSocket socket) {
        if (uuid == null || socket == null) {
            return;
        }
        ProxyWebSocket previous = pendingJoins.put(uuid, socket);
        if (previous != null && previous != socket) {
            previous.onProxyDisconnect();
        }
    }

    public void unregisterPendingJoin(UUID uuid, ProxyWebSocket socket) {
        if (uuid == null || socket == null) {
            return;
        }
        pendingJoins.computeIfPresent(uuid, (ignored, current) -> current == socket ? null : current);
    }

    /**
     * Close a player's browser session when they disconnect from the network.
     *
     * @param event player disconnect event
     */
    @Subscribe
    public void onDisconnect(DisconnectEvent event) {
        if (sessionManager != null) {
            sessionManager.onDisconnect(event);
        }
    }

    /**
     * Shut down all browser sessions and stop the web frontend.
     *
     * @param event proxy shutdown event
     */
    @Subscribe
    public void onProxyShutdown(ProxyShutdownEvent event) {
        if (sessionManager != null) {
            sessionManager.shutdown();
        }
        try {
            if (webServer != null) {
                webServer.stop();
            }
        } catch (Exception e) {
            logger.debug("[Proxy] Failed to stop web server", e);
        }
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
    }

    /**
     * Get the proxy server instance.
     * @return Velocity's {@link ProxyServer}
     */
    public ProxyServer getServer() {
        return server;
    }

    /**
     * Get this plugin's logger.
     * @return SLF4J logger scoped to this plugin
     */
    public Logger getLogger() {
        return logger;
    }

    /**
     * Get the web client password store.
     * @return the shared {@link ProxyPasswordStore}, or {@code null} before initialization
     */
    public ProxyPasswordStore getPasswordStore() {
        return passwordStore;
    }

    public AuthTokens getAuthTokens() {
        return authTokens;
    }

    public boolean isTokenMode() {
        return "token".equalsIgnoreCase(configFile.getString("proxy.security.auth-type", "password"));
    }

    /**
     * Get the authentication rate limiter.
     * @return the shared auth rate limiter
     */
    public AuthRateLimiter getAuthRateLimiter() {
        return authRateLimiter;
    }

    /**
     * Get the session manager.
     * @return the {@link ProxySessionManager}
     */
    public ProxySessionManager getSessionManager() {
        return sessionManager;
    }

    /**
     * Get how long a browser session may stay idle before being dropped.
     * @return idle timeout in minutes
     */
    public int getProxyIdleTimeoutMinutes() {
        return 2;
    }

    public ProxyWebFileManager getWebFileManager() {
        return webFileManager;
    }

    public boolean isValidControlSecret(String secret) {
        String configured = configFile.getString("proxy.shared-secret", "");
        return secret != null && !configured.isBlank()
                && MessageDigest.isEqual(configured.getBytes(StandardCharsets.UTF_8), secret.getBytes(StandardCharsets.UTF_8));
    }

    public JSONObject updatePlayerState(UUID uuid, String username, boolean joined) {
        Player player = server.getPlayer(uuid).orElse(null);
        return sessionManager.updatePlayerState(uuid, username, joined, passwordStore, player, getTransferTimeoutSeconds());
    }

    private int getTransferTimeoutSeconds() {
        return Math.max(1, configFile.getInt("proxy.transfer-timeout-seconds", 60));
    }

    /**
     * Scheduler for pending-join polls (daemon single thread).
     */
    public ScheduledExecutorService getScheduler() {
        return scheduler;
    }

    /**
     * Seconds to wait after a valid web password for the player to appear on the proxy.
     * Mirrors backend {@code client.vctimeout}.
     */
    public int getJoinTimeoutSeconds() {
        return Math.max(1, configFile.getInt("proxy.join-timeout-seconds", 60));
    }

    public String getWebDefaultLanguage() {
        String value = configFile.getString("web.default-language", "en");
        return value == null || value.isBlank() ? "en" : value.trim().toLowerCase();
    }

    public String getWebServerName() {
        String value = configFile.getString("web.server-name", "Simple Voice Chat");
        return value == null || value.isBlank() ? "Simple Voice Chat" : value.trim();
    }

    public String getWebTagline() {
        String value = configFile.getString("web.tagline", "");
        return value == null ? "" : value.trim();
    }

    public String getWebDefaultTheme() {
        String value = configFile.getString("web.default-theme", "light");
        if (value == null) {
            return "light";
        }
        value = value.trim().toLowerCase();
        return "dark".equals(value) || "light".equals(value) ? value : "light";
    }

    /**
     * Floodgate username prefix when Floodgate is present on the proxy; otherwise {@code "."}.
     */
    public String getFloodgateUsernamePrefix() {
        String configured = configFile.getString("web.floodgate-username-prefix", null);
        if (configured != null) {
            return configured;
        }
        try {
            Class<?> api = Class.forName("org.geysermc.floodgate.api.FloodgateApi");
            Object instance = api.getMethod("getInstance").invoke(null);
            Object prefix = api.getMethod("getPlayerPrefix").invoke(instance);
            return prefix != null ? String.valueOf(prefix) : ".";
        } catch (Throwable ignored) {
            return ".";
        }
    }

    /**
     * Track an authenticated browser session for a player.
     *
     * @param uuid   UUID of the player the session belongs to
     * @param socket the authenticated browser session
     */
    public void registerSession(UUID uuid, ProxyWebSocket socket) {
        if (sessionManager != null) {
            sessionManager.registerSession(uuid, socket);
        }
    }

    /**
     * Remove a browser session from tracking.
     *
     * @param uuid   UUID of the player
     * @param socket session expected to currently be registered
     */
    public void unregisterSession(UUID uuid, ProxyWebSocket socket) {
        if (sessionManager != null) {
            sessionManager.unregisterSession(uuid, socket);
        }
    }

    /**
     * Resolve the backend WebSocket URL configured for the server a player is on.
     *
     * @param player player whose current server is used as lookup key
     * @return configured backend URL, or {@code ""} when unconfigured
     */
    public String resolveClientUrl(Player player) {
        String serverName = player.getCurrentServer()
                .map(conn -> conn.getServerInfo().getName())
                .orElse("default");
        return resolveClientUrl(serverName);
    }

    /** Fall back only for absent entries; an explicitly disabled backend stays blocked. */
    public String resolveClientUrl(String clientName) {
        String normalized = clientName == null ? "default" : clientName.trim();
        if (normalized.isEmpty()) {
            normalized = "default";
        }

        String path = "clients." + normalized;
        if (!configFile.has(path)) {
            path = "clients.default";
        }
        return configFile.getBoolean(path + ".enabled", true)
                ? configFile.getString(path + ".url", "") : "";
    }

    /**
     * Sign a proxy auth token for a player using the secret configured for the
     * global {@code proxy.shared_secret}. All backends use the same signing
     * secret so browser sessions can transfer between servers.
     *
     * @param uuid       UUID of the player to issue the token for
     * @param username   username of the player to issue the token for
     * @param clientName name of the backend client entry the token targets
     * @param clientType    client kind from the login request
     * @param clientVersion server release the client targets
     * @param clientBuild   client build id
     * @return the signed ticket the relay presents to the backend
     * @throws IllegalStateException if no non-blank signing secret is configured
     */
    public synchronized String createProxyToken(UUID uuid, String username, String clientName,
                                                String clientType, String clientVersion, String clientBuild) {
        String normalized = clientName == null ? "default" : clientName.trim();
        if (normalized.isEmpty()) {
            normalized = "default";
        }
        String secret = configFile.getString("proxy.shared-secret", "");
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("No nonblank signing secret configured for client " + normalized);
        }
        int ttlSeconds = configFile.getInt("proxy.token-ttl-seconds", 120);
        return ProxyAuthToken.create(uuid, username, secret, Duration.ofSeconds(ttlSeconds),
                clientType, clientVersion, clientBuild);
    }

    private static String newTicketKey() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public String createBrowserTicket(UUID uuid, String username,
                                      String clientType, String clientVersion, String clientBuild) {
        return ProxyAuthToken.create(uuid, username, browserTicketKey, BROWSER_TICKET_TTL,
                clientType, clientVersion, clientBuild);
    }

    public ProxyAuthToken.Claims redeemBrowserTicket(String ticket) {
        return ProxyAuthToken.validate(ticket, browserTicketKey);
    }

    private void ensureProxyDefaults() {
        configFile.migrateFromBundledDefaults("proxy");
        if (!configFile.has("proxy.join-timeout-seconds")) {
            configFile.set("proxy.join-timeout-seconds", 60);
        }
        if (!configFile.has("web.default-language")) {
            configFile.set("web.default-language", "en");
        }
        if (!configFile.has("web.server-name")) {
            configFile.set("web.server-name", "Simple Voice Chat");
        }
        if (!configFile.has("web.tagline")) {
            configFile.set("web.tagline", "");
        }
        if (!configFile.has("web.default-theme")) {
            configFile.set("web.default-theme", "light");
        }
        configFile.save();
    }

    /**
     * Prefer {@code plugins/SimpleVoice-Geyser}. If a leftover {@code plugins/svg}
     * config still exists, edits there are ignored — a common cause of “I fixed
     * the port but reload still 502s”.
     */
    private void warnIfLegacyConfigAlsoPresent() {
        Path pluginsRoot = dataDirectory.getParent();
        if (pluginsRoot == null) {
            return;
        }
        Path legacy = pluginsRoot.resolve(ProxyDataFolders.LEGACY_FOLDER);
        Path legacyYaml = legacy.resolve("config.yml");
        Path legacyJson = legacy.resolve("config.json");
        if (!dataDirectory.getFileName().toString().equals(ProxyDataFolders.PREFERRED_FOLDER)) {
            return;
        }
        if (java.nio.file.Files.isRegularFile(legacyYaml) || java.nio.file.Files.isRegularFile(legacyJson)) {
            logger.warn(
                    "[Proxy] Ignoring leftover config in {} — active file is {}/config.yml. "
                            + "Edit the SimpleVoice-Geyser copy (or delete the old svg folder).",
                    legacy.toAbsolutePath(),
                    dataDirectory.toAbsolutePath()
            );
        }
    }

    private File resolveConfigPath(String configuredPath) {
        File path = new File(configFile.getFile().getParentFile(), configuredPath);
        if (!path.isFile()) {
            throw new IllegalArgumentException("SSL file does not exist: " + path.getAbsolutePath());
        }
        return path;
    }
}
