package io.github.theodoremeyer.simplevoicegeyser.core.server.servlets;

import io.github.theodoremeyer.simplevoicegeyser.common.ConnectionStates;
import io.github.theodoremeyer.simplevoicegeyser.core.SvgCore;
import io.github.theodoremeyer.simplevoicegeyser.core.audio.MicAudioFormat;
import io.github.theodoremeyer.simplevoicegeyser.core.server.connection.SvgConnection;
import io.github.theodoremeyer.simplevoicegeyser.core.server.connection.auth.ConnectionAuthenticator;
import io.github.theodoremeyer.simplevoicegeyser.core.server.packets.PacketHandler;
import io.github.theodoremeyer.simplevoicegeyser.core.server.packets.SessionJoin;
import io.github.theodoremeyer.simplevoicegeyser.core.session.SessionNegotiation;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.api.annotations.*;
import org.json.JSONObject;

import java.io.IOException;
import java.time.Duration;
import java.util.Arrays;
import java.util.UUID;

/**
 * Jetty WebSocket endpoint for SVG voice and control traffic.
 */
@WebSocket
public final class JettyWebSocket {

    /** Shared password / join authenticator for new sessions. */
    public static final ConnectionAuthenticator AUTHENTICATOR =
            new ConnectionAuthenticator();

    private static final PacketHandler packetHandler = new PacketHandler();

    private Session session;
    private SvgConnection connection;
    private UUID pendingJoinUuid;
    private long binaryFrameCount = 0;
    private long binaryByteCount = 0;
    private long controlMessageCount = 0;
    private long joinAttemptCount = 0;
    private SessionNegotiation sessionNegotiation;
    private final ConnectionAuthenticator.Redeemed ticket;

    public JettyWebSocket() {
        this(null);
    }

    public JettyWebSocket(ConnectionAuthenticator.Redeemed ticket) {
        this.ticket = ticket;
    }

    /**
     * Initializes idle timeout for a new session.
     *
     * @param session new Jetty websocket session
     */
    @OnWebSocketConnect
    public void onConnect(Session session) {
        this.session = session;
        session.setIdleTimeout(Duration.ofMinutes(SvgCore.getConfig().IDLE_TIMEOUT.get()));
        SvgCore.getLogger().info("[Websocket] WebSocket connected: " + session.getRemoteAddress());
        SvgCore.getLogger().debug("WebSocket: Session opened remote=" + session.getRemoteAddress());
        if (ticket != null) {
            SessionJoin.start(this, ticket);
        }
    }

    /**
     * Handles JSON control packets from the web client.
     *
     * @param message UTF-8 JSON object with a {@code type} field
     */
    @OnWebSocketMessage
    public void onMessage(String message) {
        controlMessageCount++;

        if (message == null || message.trim().isEmpty()) {
            return;
        }

        message = message.trim();

        if (!message.startsWith("{")) {
            sendRaw(ConnectionStates.MessageType.ERROR,
                    "Invalid input. Expected a JSON object.", false);
            return;
        }

        try {
            JSONObject json = new JSONObject(message);
            String type = json.getString("type");
            SvgCore.getLogger().debug("WebSocket: Control message #" + controlMessageCount + " type=" + type);

            packetHandler.handle(this, json);

        } catch (Exception e) {
            SvgCore.getLogger().severe("[VCBridge] Exception: " + e.getMessage());
            SvgCore.getLogger().debug("VCBridge: error reading client data", e);
        }
    }

    /**
     * Forwards authenticated microphone binary frames to the in-game voice pipeline.
     *
     * @param buffer frame bytes
     * @param offset start index in {@code buffer}
     * @param length number of bytes in the frame
     */
    @OnWebSocketMessage
    public void onMessage(byte[] buffer, int offset, int length) {
        if (connection == null || !connection.isAuthenticated()) {
            SvgCore.getLogger().debug("WebSocket: Dropping pre-auth binary frame bytes=" + length);
            return;
        }

        if (!enforceMicFormatPolicy()) {
            return;
        }

        binaryFrameCount++;
        binaryByteCount += length;
        if (binaryFrameCount % 100 == 0) {
            SvgCore.getLogger().debug(
                    "WebSocket: binary stats uuid=" + connection.getUuid()
                            + " frames=" + binaryFrameCount
                            + " bytes=" + binaryByteCount
            );
        }

        if (connection.getAudioSender() != null) {
            if (!MicAudioFormat.OPUS.acceptsPacketLength(length)) {
                SvgCore.getLogger().debug("WebSocket: Dropping malformed opus"
                        + " microphone frame bytes=" + length);
                return;
            }
            byte[] packet = Arrays.copyOfRange(buffer, offset, offset + length);
            connection.getAudioSender().sendEncodedOpus(packet);
        } else {
            SvgCore.getLogger().debug("WebSocket: audioSender is null for uuid=" + connection.getUuid() + ", dropping binary frame");
        }
    }

    /**
     * Tears down pending join state and removes the SVG connection from the manager.
     *
     * @param statusCode websocket close code
     * @param reason     close reason from the client or server
     */
    @OnWebSocketClose
    public void onClose(int statusCode, String reason) {
        SvgCore.getLogger().debug(
                "WebSocket: Session close status=" + statusCode
                        + " reason=" + reason
                        + " authenticated=" + (connection != null && connection.isAuthenticated())
                        + " controlMessages=" + controlMessageCount
                        + " binaryFrames=" + binaryFrameCount
                        + " capabilities=" + (sessionNegotiation == null ? "n/a" : sessionNegotiation.getCapabilities())
        );

        if (pendingJoinUuid != null) {
            SvgCore.getPendingJoinWaiter().cancelForSocket(pendingJoinUuid, this);
            pendingJoinUuid = null;
        }

        if (connection != null) {
            SvgCore.getLogger().info(
                    "[WebSocket] Closed for "
                            + connection.getPlayer().getName()
                            + ": "
                            + statusCode
                            + " - "
                            + reason
            );

            connection.disconnect(statusCode, reason);
            SvgCore.getConnectionManager().remove(connection);
        } else {
            SvgCore.getLogger().info("[WebSocket] Closed unknown session: " + reason);
        }
    }

    /**
     * Logs websocket errors; timeouts and benign disconnects are downgraded.
     *
     * @param error throwable from Jetty
     */
    @OnWebSocketError
    public void onError(Throwable error) {
        if (error instanceof org.eclipse.jetty.websocket.api.exceptions.WebSocketTimeoutException
                || error instanceof org.eclipse.jetty.websocket.core.exception.WebSocketTimeoutException) {

            String sessionName = connection != null ? connection.getPlayer().getName() : "unknown session";
            SvgCore.getLogger().info("[WebSocket] Session timed out for " + sessionName);
            return;
        }

        if (isBenignDisconnect(error)) {
            SvgCore.getLogger().debug("WebSocket: benign disconnect", error);
            return;
        }

        String type = error == null
                ? "Unknown"
                : error.getClass().getSimpleName();

        String message = error == null || error.getMessage() == null
                ? "<no message>"
                : error.getMessage();

        SvgCore.getLogger().debug("WebSocket: websocket error", error);
        SvgCore.getLogger().info("[WebSocket] Error: " + type + ": " + message);
    }

    private static boolean isBenignDisconnect(Throwable error) {
        if (error == null) {
            return false;
        }
        if (error instanceof java.nio.channels.ClosedChannelException
                || error instanceof java.io.EOFException) {
            return true;
        }
        if (error instanceof IOException) {
            String message = error.getMessage();
            if (message != null) {
                String lower = message.toLowerCase();
                return lower.contains("closed") || lower.contains("broken pipe");
            }
        }
        return false;
    }

    /**
     * Sends a typed status or error line before the client is fully connected.
     *
     * @param type    message kind for the web UI
     * @param message human-readable text
     * @param fatal   whether the client should treat this as session-ending
     */
    public void sendRaw(ConnectionStates.MessageType type, String message, boolean fatal) {
        sendRaw(type, message, fatal, false, -1);
    }

    /**
     * Send a message to the client.
     * @param type                message kind for the web UI
     * @param message             human-readable text
     * @param fatal               whether the client should treat this as session-ending
     * @param waitingForMinecraft when true, web UI shows the pending-join panel
     * @param joinTimeoutSeconds  countdown hint for the UI; ignored when {@code <= 0}
     */
    public void sendRaw(
            ConnectionStates.MessageType type,
            String message,
            boolean fatal,
            boolean waitingForMinecraft,
            int joinTimeoutSeconds
    ) {
        if (session == null || !session.isOpen()) {
            return;
        }

        if (fatal) {
            String who = connection != null && connection.getPlayer() != null
                    ? connection.getPlayer().getName()
                    : "pre-auth";
            SvgCore.getLogger().warning(
                    "[WebSocket] Fatal to browser for " + who
                            + " type=" + type.getJsonString()
                            + " message=" + message
            );
        }

        JSONObject json = new JSONObject();
        json.put("type", type.getJsonString());
        json.put("message", message);
        json.put("fatal", fatal);
        if (waitingForMinecraft) {
            json.put("waitingForMinecraft", true);
            if (joinTimeoutSeconds > 0) {
                json.put("joinTimeoutSeconds", joinTimeoutSeconds);
            }
        }

        try {
            session.getRemote().sendString(json.toString());
        } catch (IOException e) {
            SvgCore.getLogger().warning("WebSocket: Failed to send raw packet: " + e.getMessage());
        }
    }

    /**
     * Sends a JSON control packet when the session is open.
     *
     * @param json payload to serialize
     * @return {@code false} when the session is closed or send failed
     */
    public boolean sendJson(JSONObject json) {
        if (session == null || !session.isOpen()) {
            return false;
        }

        try {
            session.getRemote().sendString(json.toString());
            return true;
        } catch (IOException e) {
            SvgCore.getLogger().debug("WebSocket: Failed to send JSON packet", e);
            return false;
        }
    }

    /**
     * Rejects microphone frames until the required Opus capabilities are reported.
     *
     * @return {@code true} when binary mic data may be accepted
     */
    public boolean enforceMicFormatPolicy() {
        boolean allowed = sessionNegotiation != null
                && sessionNegotiation.supports("opus-mic")
                && sessionNegotiation.supports("opus-decode");
        if (allowed) {
            return true;
        }
        if (session != null && session.isOpen()) {
            sendRaw(ConnectionStates.MessageType.ERROR,
                    "This client must support the current Opus audio protocol.", true);
            session.close(ConnectionStates.DisconnectCodes.FATAL_ERROR.getCode(),
                    "Opus microphone audio required");
        }
        return false;
    }


    /**
     * Authenticated SVG connection for this socket.
     *
     * @return connection, or null before join
     */
    public SvgConnection getConnection() {
        return connection;
    }

    /**
     * Client session information and capabilities.
     *
     * @return session information, or null before capabilities arrive
     */
    public SessionNegotiation getSessionNegotiation() {
        return sessionNegotiation;
    }

    /**
     * Underlying Jetty websocket session.
     *
     * @return Jetty session for this endpoint
     */
    public Session getSession() {
        return session;
    }

    /**
     * Binds the authenticated connection after password join completes.
     *
     * @param connection active SVG connection
     */
    public void setConnection(SvgConnection connection) {
        this.connection = connection;
        if (connection != null && sessionNegotiation != null) {
            connection.setSessionNegotiation(sessionNegotiation);
        }
    }

    /**
     * Marks this session as waiting for the player to join Minecraft.
     *
     * @param uuid player uuid
     */
    public void setPendingJoinUuid(UUID uuid) {
        this.pendingJoinUuid = uuid;
    }

    /**
     * Clears the pending-join marker when it still matches {@code uuid}.
     *
     * @param uuid player uuid
     */
    public void clearPendingJoinUuid(UUID uuid) {
        if (uuid != null && uuid.equals(this.pendingJoinUuid)) {
            this.pendingJoinUuid = null;
        }
    }

    /**
     * Increments join-attempt telemetry for this session.
     *
     * @return updated attempt count
     */
    public long addJoinAttempt() {
        ++joinAttemptCount;
        return joinAttemptCount;
    }

    /**
     * Stores client session information after capability validation.
     *
     * @param sessionNegotiation client session information
     */
    public void setSessionNegotiation(SessionNegotiation sessionNegotiation) {
        this.sessionNegotiation = sessionNegotiation;
        if (connection != null) connection.setSessionNegotiation(sessionNegotiation);
    }
}
