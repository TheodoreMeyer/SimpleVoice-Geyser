package io.github.theodoremeyer.simplevoicegeyser.core.server.connection;

import de.maxhenkel.voicechat.api.VoicechatConnection;
import de.maxhenkel.voicechat.api.VoicechatServerApi;
import io.github.theodoremeyer.simplevoicegeyser.common.ConnectionStates;
import io.github.theodoremeyer.simplevoicegeyser.core.SvgCore;
import io.github.theodoremeyer.simplevoicegeyser.core.api.sender.SvgPlayer;
import io.github.theodoremeyer.simplevoicegeyser.core.audio.SvgAudioListener;
import io.github.theodoremeyer.simplevoicegeyser.core.audio.SvgAudioSender;
import io.github.theodoremeyer.simplevoicegeyser.core.server.connection.auth.AuthException;
import io.github.theodoremeyer.simplevoicegeyser.core.server.connection.compatibility.ClientIdentity;
import io.github.theodoremeyer.simplevoicegeyser.core.session.SessionNegotiation;
import org.eclipse.jetty.websocket.api.Session;
import org.json.JSONObject;

import java.io.IOException;
import java.util.UUID;
import java.util.Map;

/**
 * Represents a single active websocket + voice connection.
 * <p>
 * This is the authoritative runtime state for a client.
 */
public final class SvgConnection {

    private final UUID uuid;
    private final Session session;
    private final SvgPlayer player;
    private SvgAudioSender audioSender;
    private SvgAudioListener audioListener;
    private volatile SessionNegotiation sessionNegotiation;
    private final ClientIdentity clientIdentity;
    private volatile boolean authenticated;
    private volatile boolean closed;
    private Map<UUID, Boolean> nearbySnapshot;

    public Map<UUID, Boolean> getNearbySnapshot() {
        return nearbySnapshot;
    }

    public void setNearbySnapshot(Map<UUID, Boolean> snapshot) {
        nearbySnapshot = snapshot;
    }

    /**
     * Create a Connection
     * @param session associated Session
     * @param player associated player
     * @param sessionNegotiation negotiation for audio
     * @param clientIdentity the Client's Identity
     */
    SvgConnection(
            Session session,
            SvgPlayer player,
            SessionNegotiation sessionNegotiation,
            ClientIdentity clientIdentity
    ) {
        this.player = player;
        this.uuid = player.getUniqueId();
        this.session = session;
        this.sessionNegotiation = sessionNegotiation;
        this.clientIdentity = clientIdentity;
    }

    /**
     * Authenticate the session for the player
     * @throws AuthException exception if authentication fails
     */
    public synchronized void authenticate() throws AuthException {
        if (authenticated) {
            return;
        }

        VoicechatServerApi api = SvgCore.getBridge().getVcServerApi();
        if (api == null) {
            throw new AuthException("VoicechatServerApi is null");
        }

        VoicechatConnection connection = api.getConnectionOf(uuid);
        if (connection == null) {
            throw new AuthException("VoicechatConnection is null for: " + uuid);
        }

        if (connection.isInstalled()) {
            throw new AuthException("Player has Simple Voice Chat mod installed");
        }

        audioListener = new SvgAudioListener(uuid, session, api);
        if (!audioListener.registerListener()) {
            audioListener = null;
            throw new AuthException("Failed to register audio listener for: " + uuid);
        }

        audioSender = new SvgAudioSender(api, uuid);
        authenticated = true;

        SvgCore.getLogger().debug(
                "SvgConnection: Authenticated connection: "
                        + uuid
                        + " client="
                        + clientIdentity.toLogString()
        );
    }

    /**
     * Disconnect the SvgConnection from SVC and the session
     * @param code close code
     * @param reason close reason
     */
    public synchronized void disconnect(int code, String reason) {
        if (closed) {
            return;
        }

        closed = true;
        authenticated = false;

        if (audioSender != null) {
            try {
                audioSender.unregister();
            } catch (Exception e) {
                SvgCore.getLogger().debug("SvgConnection: Failed to unregister audio sender", e);
            }
        }

        if (audioListener != null) {
            try {
                audioListener.unRegister();
            } catch (Exception e) {
                SvgCore.getLogger().debug("SvgConnection: Failed to unregister audio listener", e);
            }
        }

        if (session.isOpen()) {
            try {
                session.close(code, reason);
            } catch (Exception e) {
                SvgCore.getLogger().debug("SvgConnection: Failed to close websocket session", e);
            }
        }

        String who = player != null ? player.getName() : String.valueOf(uuid);
        if (isClientFatalClose(code)) {
            SvgCore.getLogger().warning(
                    "[WebSocket] Fatal disconnect for " + who
                            + " code=" + code
                            + " reason=" + reason
            );
        } else {
            SvgCore.getLogger().info(
                    "[WebSocket] Disconnected " + who
                            + " code=" + code
                            + " reason=" + reason
            );
        }

        if (player.isOnline()) {
            player.sendMessage(SvgCore.getPrefix() + "Audio Disconnected");
        }
    }

    private static boolean isClientFatalClose(int code) {
        return code == ConnectionStates.DisconnectCodes.PLAYER_LEAVE.getCode()
                || code == ConnectionStates.DisconnectCodes.FATAL_ERROR.getCode()
                || code == ConnectionStates.DisconnectCodes.PACKET_ERROR.getCode();
    }

    /**
     * Send JSON data to the client
     * @param json JSON packet
     */
    public void sendJson(JSONObject json) {
        if (closed || !session.isOpen()) {
            return;
        }

        try {
            session.getRemote().sendString(json.toString());
        } catch (IOException e) {
            // Transient write failures used to close with FATAL_ERROR (4004), which
            // permanently disables web reconnect ("Fatale verbreking"). Prefer a
            // reconnectable close so a busy audio session can recover.
            SvgCore.getLogger().warning(
                    "[WebSocket] Packet send failure for "
                            + (player != null ? player.getName() : uuid)
                            + " — closing reconnectably: " + e.getMessage()
            );
            disconnect(1011, "packet_send_failure");
        }
    }

    /**
     * Send a message to the client
     * @param type message type
     * @param message message content
     * @param fatal whether the message is fatal
     */
    public void sendMessage(ConnectionStates.MessageType type, String message, boolean fatal) {
        JSONObject json = new JSONObject();
        json.put("type", type.getJsonString());
        json.put("message", message);
        json.put("fatal", fatal);
        sendJson(json);
    }

    /**
     * Send an error to the client
     * @param message error message
     * @param fatal whether the error is fatal
     */
    public void sendError(String message, boolean fatal) {
        sendMessage(ConnectionStates.MessageType.ERROR, message, fatal);
    }

    /**
     * Send a status message
     * @param message message to send
     */
    public void sendStatus(String message) {
        sendMessage(ConnectionStates.MessageType.STATUS, message, false);
    }

    /**
     * Send a Chat Message to the client
     * @param message chat message (plain text)
     */
    public void sendChat(String message) {
        sendChat(message, null);
    }

    /**
     * Send a chat line with optional HTML (ranks / MiniMessage colors) for the web panel.
     *
     * @param message plain text fallback
     * @param html    safe HTML body, or null for plain-only
     */
    public void sendChat(String message, String html) {
        JSONObject json = new JSONObject();
        json.put("type", ConnectionStates.MessageType.CHAT.getJsonString());
        json.put("message", message);
        json.put("fatal", false);
        if (html != null && !html.isBlank()) {
            json.put("html", html);
        }
        sendJson(json);
    }

    /**
     * Send a fatal message to the client
     * @param message fatal message
     * @param closeCode close code
     * @param closeReason close reason
     */
    public void sendFatal(String message, int closeCode, String closeReason) {
        SvgCore.getLogger().warning(
                "[WebSocket] Sending fatal to "
                        + (player != null ? player.getName() : uuid)
                        + ": " + message
                        + " (close=" + closeCode + "/" + closeReason + ")"
        );
        sendError(message, true);
        disconnect(closeCode, closeReason);
    }

    /**
     * Get the Associated player's UUID
     * @return Uuid
     */
    public UUID getUuid() {
        return uuid;
    }

    /** @return immutable session information reported by the connected client */
    public SessionNegotiation getSessionNegotiation() { return sessionNegotiation; }

    /** Stores the first completed session report, leaving it immutable thereafter. */
    public void setSessionNegotiation(SessionNegotiation sessionNegotiation) {
        if (this.sessionNegotiation == null) {
            this.sessionNegotiation = sessionNegotiation;
        }
    }

    /**
     * Get the associated player
     * @return SvgPlayer
     */
    public SvgPlayer getPlayer() {
        return player;
    }

    /**
     * Check if the Connection has authenticated yet
     * @return if it has authenticated
     */
    public boolean isAuthenticated() {
        return authenticated;
    }

    /**
     * Check to see if the connection has closed
     * @return is closed
     */
    public boolean isClosed() {
        return closed;
    }

    /**
     * Get the AudioSender that this Connection handles
     * @return AudioSender
     */
    public SvgAudioSender getAudioSender() {
        return audioSender;
    }

    /**
     * Get the Client's Identity
     * <p>
     * May be removed, and is unused
     * @return ClientIdentity
     */
    public ClientIdentity getClientIdentity() {
        return clientIdentity;
    }
}
