package io.github.theodoremeyer.simplevoicegeyser.velocity.proxy;

import com.velocitypowered.api.proxy.Player;
import io.github.theodoremeyer.simplevoicegeyser.common.ConnectionStates;
import io.github.theodoremeyer.simplevoicegeyser.velocity.VelocityPlugin;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketClose;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketConnect;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketError;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketMessage;
import org.eclipse.jetty.websocket.api.annotations.WebSocket;
import org.json.JSONObject;

import java.io.IOException;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Server-side handler for one browser WebSocket session.
 * <p>
 * Until a session is authenticated via a {@code join} message it only accepts
 * that handshake; afterwards all text and binary frames are relayed to the
 * player's current backend through a {@link BackendRelay}. When the player
 * switches servers, {@link #reconnectBackend(String, String)} moves the same browser
 * session onto the new backend.
 */
@WebSocket
public final class ProxyWebSocket {

    private static final int MAX_WEB_CHAT_LENGTH = 200;
    private static final long PENDING_POLL_MS = 250L;

    private final VelocityPlugin plugin;

    private Session session;
    private PlayerState playerState;
    private final Object lifecycleLock = new Object();

    private final AtomicBoolean pendingJoinActive = new AtomicBoolean(false);
    private ScheduledFuture<?> pendingPollTask;
    private ScheduledFuture<?> pendingTimeoutTask;
    private JSONObject pendingJoinJson;

    /**
     * Create a handler for a new browser session.
     *
     * @param plugin the plugin instance used for config, auth, and session tracking
     */
    public ProxyWebSocket(VelocityPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Called when the browser connects; applies the configured idle timeout.
     *
     * @param session the newly opened Jetty WebSocket session
     */
    @OnWebSocketConnect
    public void onConnect(Session session) {
        this.session = session;
        session.setIdleTimeout(Duration.ofMinutes(plugin.getProxyIdleTimeoutMinutes()));
        plugin.getLogger().info("[Proxy] WebSocket connected: " + session.getRemoteAddress());
    }

    /**
     * Handle a text frame from the browser. Before authentication only a
     * {@code join} request is accepted; afterwards frames are relayed to the
     * backend, with {@code capabilities} messages also cached for reconnects.
     *
     * @param message raw text frame received from the browser
     */
    @OnWebSocketMessage
    public void onMessage(String message) {
        if (message == null || message.trim().isEmpty()) {
            return;
        }

        synchronized (lifecycleLock) {
            if (playerState != null) {
                message = message.trim();
                if (message.startsWith("{")) {
                    try {
                        JSONObject json = new JSONObject(message);
                        String type = json.optString("type", "");
                        if ("capabilities".equals(type)) {
                            playerState.setCapabilitiesRequest(new JSONObject(json.toString()));
                        } else if ("create_group".equals(type) || "join_group".equals(type) || "leave_group".equals(type)) {
                            rememberGroupIntent(json);
                        }
                    } catch (Exception ignored) {
                    }
                }
                playerState.relay().forwardText(message);
                return;
            }
        }

        message = message.trim();
        if (!message.startsWith("{")) {
            sendRaw(ConnectionStates.MessageType.ERROR, "Invalid input. Expected a JSON object.", false);
            return;
        }

        try {
            JSONObject json = new JSONObject(message);
            String type = json.optString("type", "");

            if (!"join".equals(type)) {
                sendRaw(ConnectionStates.MessageType.ERROR, "Access Denied: Not authenticated.", false);
                return;
            }

            join(json);
        } catch (IllegalStateException e) {
            plugin.getLogger().error("[Proxy] Failed to create backend authentication token", e);
            sendRaw(ConnectionStates.MessageType.ERROR, "Proxy authentication is not configured.", false);
        } catch (Exception e) {
            plugin.getLogger().debug("[Proxy] Error reading client data", e);
            sendRaw(ConnectionStates.MessageType.ERROR, "Malformed message.", false);
        }
    }

    /**
     * Handle a binary frame from the browser; ignored until authenticated.
     *
     * @param buffer buffer containing the frame
     * @param offset start offset of the frame within {@code buffer}
     * @param length number of bytes in the frame
     */
    @OnWebSocketMessage
    public void onMessage(byte[] buffer, int offset, int length) {
        synchronized (lifecycleLock) {
            if (playerState == null) {
                return;
            }
            playerState.relay().forwardBinary(buffer, offset, length);
        }
    }

    /**
     * Called when the browser disconnects; tears down the backend relay and
     * unregisters the session from the plugin.
     *
     * @param statusCode WebSocket close code sent by the browser
     * @param reason     human-readable close reason
     */
    @OnWebSocketClose
    public void onClose(int statusCode, String reason) {
        String who;
        synchronized (lifecycleLock) {
            who = playerState != null ? playerState.username() : "unauthenticated";
        }
        if (isClientFatalClose(statusCode)) {
            plugin.getLogger().warn(
                    "[Proxy] Browser session fatal close for " + who
                            + " code=" + statusCode
                            + " reason=" + reason
            );
        } else {
            plugin.getLogger().info(
                    "[Proxy] Browser session close for " + who
                            + " code=" + statusCode
                            + " reason=" + reason
            );
        }
        cancelPendingJoin();
        UUID uuid = null;
        synchronized (lifecycleLock) {
            if (playerState != null) {
                uuid = playerState.uuid();
                playerState.close(statusCode, reason);
                playerState = null;
            }
        }
        if (uuid != null) {
            plugin.unregisterSession(uuid, this);
        }
    }

    private static boolean isClientFatalClose(int statusCode) {
        return statusCode == ConnectionStates.DisconnectCodes.PLAYER_LEAVE.getCode()
                || statusCode == ConnectionStates.DisconnectCodes.FATAL_ERROR.getCode()
                || statusCode == ConnectionStates.DisconnectCodes.PACKET_ERROR.getCode();
    }

    /**
     * Called on WebSocket transport errors; logged at debug level only.
     *
     * @param error the error thrown by the transport
     */
    @OnWebSocketError
    public void onError(Throwable error) {
        plugin.getLogger().debug("[Proxy] websocket error", error);
    }

    /**
     * Tear down the backend relay because the player left the network,
     * closing the browser session with {@link ConnectionStates.DisconnectCodes#PLAYER_LEAVE}.
     */
    public synchronized void onProxyDisconnect() {
        cancelPendingJoin();
        synchronized (lifecycleLock) {
            if (playerState != null) {
                plugin.getLogger().warn(
                        "[Proxy] Closing browser for " + playerState.username()
                                + " because the player left the proxy network"
                );
                playerState.close(ConnectionStates.DisconnectCodes.PLAYER_LEAVE.getCode(), "left the game");
                playerState = null;
            }
        }
    }

    /** Notify the browser that the backend is temporarily changing servers. */
    public void beginServerChange() {
        synchronized (lifecycleLock) {
            if (playerState != null) {
                sendRaw(ConnectionStates.MessageType.STATUS, "Changing server", false);
            }
        }
    }

    /**
     * Move an authenticated browser session to a different backend, e.g. when
     * the player switched Velocity servers. Rebuilds the join payload with a
     * fresh proxy token for the new backend.
     *
     * @param clientName configured client name of the new backend
     * @param backendUrl WebSocket URL of the new backend
     */
    public void reconnectBackend(String clientName, String backendUrl) {
        synchronized (lifecycleLock) {
            if (playerState == null || playerState.joinRequest() == null) {
                return;
            }

            if (backendUrl == null || backendUrl.isBlank()) {
                String message = "Proxy backend is not configured for this server.";
                plugin.getLogger().warn(
                        "[Proxy] Fatal disconnect for " + playerState.username()
                                + ": " + message + " (client=" + clientName + ")"
                );
                sendRaw(ConnectionStates.MessageType.ERROR, message, true);
                playerState.close(ConnectionStates.DisconnectCodes.FATAL_ERROR.getCode(), message);
                return;
            }
            if (playerState.isOn(backendUrl)) {
                return;
            }

            playerState.changeBackend(clientName, backendUrl);
        }
    }

    private void join(@NonNull JSONObject json) {
        if (playerState != null || pendingJoinActive.get()) {
            sendRaw(ConnectionStates.MessageType.ERROR, "Already authenticated.", false);
            return;
        }

        String username = json.optString("username", "").trim();
        String password = json.optString("password", "");
        if (username.isEmpty()) {
            sendRaw(ConnectionStates.MessageType.ERROR, "Username required.", false);
            return;
        }

        String authKey = username.toLowerCase(Locale.ROOT);
        if (plugin.getAuthRateLimiter() != null && !plugin.getAuthRateLimiter().allow(authKey)) {
            sendRaw(ConnectionStates.MessageType.ERROR, "Too many failed login attempts. Reset your password in-game with /svg pswd [password].", false);
            return;
        }

        if (!plugin.getPasswordStore().validatePassword(username, password)) {
            if (plugin.getAuthRateLimiter() != null) {
                plugin.getAuthRateLimiter().recordFailure(authKey);
            }
            sendRaw(ConnectionStates.MessageType.ERROR, "Access Denied: Invalid username or password.", false);
            return;
        }

        if (plugin.getAuthRateLimiter() != null) {
            plugin.getAuthRateLimiter().reset(authKey);
        }

        UUID accountUuid = plugin.getPasswordStore().getUUID(username);
        Player player = findOnlinePlayer(username, accountUuid);
        // Must already be on a backend: getCurrentServer() is empty while the
        // player is still connecting to Velocity, which previously fell back to
        // clients.default and failed when default was disabled.
        if (player != null && player.getCurrentServer().isPresent()) {
            completeAuthenticatedJoin(json, player);
            return;
        }

        beginPendingJoin(json, username, accountUuid);
    }

    private void beginPendingJoin(JSONObject json, String username, UUID accountUuid) {
        int timeoutSeconds = plugin.getJoinTimeoutSeconds();
        pendingJoinJson = new JSONObject(json.toString());
        pendingJoinActive.set(true);
        if (accountUuid != null) {
            plugin.registerPendingJoin(accountUuid, this);
        }

        // Explicit flag so the web UI does not depend only on English message text.
        sendPendingStatus(
                "Waiting for you to join Minecraft... (" + timeoutSeconds + "s)",
                timeoutSeconds
        );
        plugin.getLogger().info(
                "[Proxy] Pending join for " + username
                        + " (" + accountUuid + "); waiting up to " + timeoutSeconds + "s"
        );

        ScheduledExecutorService scheduler = plugin.getScheduler();
        if (scheduler == null) {
            plugin.getLogger().error("[Proxy] Pending-join scheduler missing; cannot wait for Minecraft join");
            expirePendingJoin();
            return;
        }
        pendingPollTask = scheduler.scheduleAtFixedRate(
                () -> {
                    try {
                        if (!pendingJoinActive.get()) {
                            return;
                        }
                        Player online = findOnlinePlayer(username, accountUuid);
                        if (online != null && online.getCurrentServer().isPresent()) {
                            finishPendingJoin(online);
                        }
                    } catch (Throwable t) {
                        plugin.getLogger().warn("[Proxy] Pending join poll error", t);
                    }
                },
                PENDING_POLL_MS,
                PENDING_POLL_MS,
                TimeUnit.MILLISECONDS
        );

        pendingTimeoutTask = scheduler.schedule(
                this::expirePendingJoin,
                Math.max(1, timeoutSeconds),
                TimeUnit.SECONDS
        );
    }

    /**
     * Called from Velocity {@code ServerConnectedEvent} when the player lands on a backend
     * while this browser session is still waiting.
     */
    public void onPlayerReady(Player player) {
        if (player == null) {
            return;
        }
        if (!pendingJoinActive.get()) {
            return;
        }
        if (player.getCurrentServer().isEmpty()) {
            sendPendingStatus("Waiting for you to finish joining a server...", plugin.getJoinTimeoutSeconds());
            return;
        }
        finishPendingJoin(player);
    }

    private void finishPendingJoin(Player player) {
        if (!pendingJoinActive.compareAndSet(true, false)) {
            return;
        }
        cancelPendingJoinTasksOnly();
        if (player != null) {
            plugin.unregisterPendingJoin(player.getUniqueId(), this);
        }
        JSONObject json = pendingJoinJson;
        pendingJoinJson = null;
        if (json == null || session == null || !session.isOpen()) {
            return;
        }
        completeAuthenticatedJoin(json, player);
    }

    private void expirePendingJoin() {
        if (!pendingJoinActive.compareAndSet(true, false)) {
            return;
        }
        cancelPendingJoinTasksOnly();
        UUID pendingUuid = null;
        try {
            if (pendingJoinJson != null) {
                String username = pendingJoinJson.optString("username", "");
                pendingUuid = plugin.getPasswordStore().getUUID(username);
            }
        } catch (Exception ignored) {
            // best-effort cleanup
        }
        if (pendingUuid != null) {
            plugin.unregisterPendingJoin(pendingUuid, this);
        }
        pendingJoinJson = null;
        sendRaw(
                ConnectionStates.MessageType.ERROR,
                "You did not join the Minecraft server in time. Join the game, then try again.",
                true
        );
        if (session != null && session.isOpen()) {
            try {
                session.close(ConnectionStates.DisconnectCodes.TIMEOUT.getCode(), "join_wait_expired");
            } catch (Exception e) {
                plugin.getLogger().debug("[Proxy] Failed to close after join wait expiry", e);
            }
        }
    }

    private void cancelPendingJoin() {
        UUID pendingUuid = null;
        try {
            if (pendingJoinJson != null) {
                pendingUuid = plugin.getPasswordStore().getUUID(pendingJoinJson.optString("username", ""));
            }
        } catch (Exception ignored) {
            // best-effort
        }
        pendingJoinActive.set(false);
        pendingJoinJson = null;
        cancelPendingJoinTasksOnly();
        if (pendingUuid != null) {
            plugin.unregisterPendingJoin(pendingUuid, this);
        }
    }

    private void cancelPendingJoinTasksOnly() {
        if (pendingPollTask != null) {
            pendingPollTask.cancel(false);
            pendingPollTask = null;
        }
        if (pendingTimeoutTask != null) {
            pendingTimeoutTask.cancel(false);
            pendingTimeoutTask = null;
        }
    }

    private void completeAuthenticatedJoin(JSONObject json, Player player) {
        Optional<String> serverName = player.getCurrentServer()
                .map(connection -> connection.getServerInfo().getName())
                .map(String::trim)
                .filter(name -> !name.isEmpty());
        if (serverName.isEmpty()) {
            // Race: player appeared on the proxy before a backend was chosen.
            // Never invent "default" (often disabled); keep waiting instead.
            sendPendingStatus("Waiting for you to finish joining a server...", plugin.getJoinTimeoutSeconds());
            if (!pendingJoinActive.get()) {
                beginPendingJoin(json, player.getUsername(), player.getUniqueId());
            }
            return;
        }

        String clientName = serverName.get();
        String backendUrl = plugin.resolveClientUrl(clientName);
        if (backendUrl == null || backendUrl.isBlank()) {
            sendRaw(ConnectionStates.MessageType.ERROR, "Proxy backend is not configured for this server.", false);
            return;
        }

        JSONObject sanitizedJoin = new JSONObject(json.toString());
        sanitizedJoin.remove("password");
        synchronized (lifecycleLock) {
            if (playerState != null) {
                return;
            }
            PlayerState newState = new PlayerState(session, plugin, player.getUniqueId(), player.getUsername());
            newState.setJoinRequest(sanitizedJoin);
            newState.connect(clientName, backendUrl);
            this.playerState = newState;
            plugin.registerSession(player.getUniqueId(), this);
        }
    }

    private Player findOnlinePlayer(String username, UUID accountUuid) {
        if (accountUuid != null) {
            Optional<Player> byUuid = plugin.getServer().getPlayer(accountUuid);
            if (byUuid.isPresent()) {
                return byUuid.get();
            }
        }
        Optional<Player> exact = plugin.getServer().getPlayer(username);
        if (exact.isPresent()) {
            return exact.get();
        }

        String prefix = plugin.getFloodgateUsernamePrefix();
        if (prefix != null && !prefix.isEmpty()) {
            if (!username.startsWith(prefix)) {
                Optional<Player> withPrefix = plugin.getServer().getPlayer(prefix + username);
                if (withPrefix.isPresent()) {
                    return withPrefix.get();
                }
            } else if (username.length() > prefix.length()) {
                Optional<Player> withoutPrefix = plugin.getServer().getPlayer(username.substring(prefix.length()));
                if (withoutPrefix.isPresent()) {
                    return withoutPrefix.get();
                }
            }
        }

        // Legacy Floodgate prefixes when config hasn't overridden them.
        for (String legacy : new String[]{".", "*"}) {
            if (prefix != null && prefix.equals(legacy)) {
                continue;
            }
            if (!username.startsWith(legacy)) {
                Optional<Player> withLegacy = plugin.getServer().getPlayer(legacy + username);
                if (withLegacy.isPresent()) {
                    return withLegacy.get();
                }
            }
        }
        return null;
    }

    private void rememberGroupIntent(JSONObject json) {
        if (playerState == null || json == null) {
            return;
        }
        String type = json.optString("type", "");
        if ("leave_group".equals(type)) {
            playerState.setGroupIntent(null);
            return;
        }
        String name = json.optString("name", "").trim();
        if (name.isEmpty()) {
            return;
        }
        String password = json.optString("password", "");
        String groupType = json.optString("groupType", json.optString("typeName", "isolated"));
        boolean preferCreate = "create_group".equals(type);
        // Joining an existing group: keep create preference if we already created this name.
        ProxyGroupIntent previous = playerState.groupIntent();
        if (!preferCreate && previous != null && previous.preferCreate()
                && previous.name().equalsIgnoreCase(name)) {
            preferCreate = true;
            if (password.isEmpty()) {
                password = previous.password();
            }
            if (groupType == null || groupType.isBlank()) {
                groupType = previous.groupType();
            }
        }
        playerState.setGroupIntent(new ProxyGroupIntent(name, password, groupType, preferCreate));
    }

    private void sendPendingStatus(String message, int timeoutSeconds) {
        if (session == null || !session.isOpen()) {
            return;
        }
        JSONObject json = new JSONObject();
        json.put("type", ConnectionStates.MessageType.STATUS.getJsonString());
        json.put("message", message);
        json.put("fatal", false);
        json.put("waitingForMinecraft", true);
        json.put("joinTimeoutSeconds", Math.max(1, timeoutSeconds));
        try {
            session.getRemote().sendString(json.toString());
        } catch (IOException e) {
            plugin.getLogger().warn("[Proxy] Failed to send pending-join status", e);
        }
    }

    private void sendRaw(ConnectionStates.MessageType type, String message, boolean fatal) {
        if (session == null || !session.isOpen()) {
            return;
        }

        if (fatal) {
            String who = playerState != null ? playerState.username() : "unauthenticated";
            plugin.getLogger().warn(
                    "[Proxy] Fatal to browser for " + who
                            + " type=" + type.getJsonString()
                            + " message=" + message
            );
        }

        JSONObject json = new JSONObject();
        // Wire string ("status"), not enum name ("STATUS"), so the web client matches.
        json.put("type", type.getJsonString());
        json.put("message", message);
        json.put("fatal", fatal);

        try {
            session.getRemote().sendString(json.toString());
        } catch (IOException e) {
            plugin.getLogger().warn("[Proxy] Failed to send raw packet", e);
        }
    }
}
