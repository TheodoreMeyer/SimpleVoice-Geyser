package io.github.theodoremeyer.simplevoicegeyser.core.server.connection;

import io.github.theodoremeyer.simplevoicegeyser.common.ConnectionStates;
import io.github.theodoremeyer.simplevoicegeyser.core.SvgCore;
import io.github.theodoremeyer.simplevoicegeyser.core.api.sender.SvgPlayer;
import io.github.theodoremeyer.simplevoicegeyser.core.server.connection.compatibility.ClientIdentity;
import io.github.theodoremeyer.simplevoicegeyser.core.session.SessionNegotiation;
import org.eclipse.jetty.websocket.api.Session;

import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The authoritative manager for all active websocket/voice connections.
 * This is the ONLY source of truth for connected clients.
 */
public final class ConnectionManager {

    private final Map<UUID, SvgConnection> connections =
            new ConcurrentHashMap<>();

    /**
     * No arg Constructor
     */
    public ConnectionManager() {}

    /**
     * Connect a session and retain client identity and reported session information.
     * @param session Session to connect
     * @param player player Session represents
     * @param sessionNegotiation reported release, build, and capabilities
     * @param clientIdentity Client's Identity
     * @return the SvgConnection
     */
    public SvgConnection connect(
            Session session,
            SvgPlayer player,
            SessionNegotiation sessionNegotiation,
            ClientIdentity clientIdentity
    ) {

        SvgConnection oldConnection = connections.remove(player.getUniqueId());

        if (oldConnection != null) {
            SvgCore.getLogger().debug(
                    "ConnectionManager: Replacing existing connection for: " + player.getUniqueId()
            );

            oldConnection.disconnect(
                    ConnectionStates.DisconnectCodes.REPLACED.getCode(),
                    "Replaced by new session"
            );
        }

        SvgConnection connection = new SvgConnection(session, player, sessionNegotiation, clientIdentity);
        connections.put(player.getUniqueId(), connection);

        SvgCore.getLogger().info(
                "[ConnectionManager] Connected: " + player.getName() + " (" + player.getUniqueId() + ")"
        );

        return connection;
    }

    /**
     * Get the Connection by Uuid
     * @param uuid player's uuid
     * @return the Connection if found
     */
    public SvgConnection get(UUID uuid) {
        return connections.get(uuid);
    }

    /**
     * All active authenticated websocket connections.
     *
     * @return unmodifiable view of live connections
     */
    public Collection<SvgConnection> getAll() {
        return Collections.unmodifiableCollection(connections.values());
    }

    /**
     * Disconnnect a Client Connection
     * @param uuid player's Uuid
     * @param code Code
     * @param reason Reason
     */
    public void disconnect(UUID uuid, int code, String reason) {
        SvgConnection connection = connections.remove(uuid);

        if (connection == null) {
            return;
        }

        connection.disconnect(code, reason);

        SvgCore.getLogger().info(
                "[ConnectionManager] Disconnected: " + uuid + " (" + reason + ")"
        );
    }

    /**
     * Remove a connection after the websocket close has already been sent.
     * @param connection the connection to remove
     */
    public void remove(SvgConnection connection) {
        if (connection == null) {
            return;
        }

        UUID uuid = connection.getUuid();
        connections.computeIfPresent(uuid, (ignored, current) -> current != connection ? current : null);
    }

    /**
     * Disconnect all Connections
     */
    public void disconnectAll() {
        disconnectAll("Server shutting down");
    }

    /**
     * Disconnect all Connections with a custom close reason.
     * @param reason websocket close reason
     */
    public void disconnectAll(String reason) {
        String closeReason = reason == null || reason.isBlank()
                ? "Server shutting down"
                : reason;
        for (SvgConnection connection : connections.values()) {
            connection.disconnect(1001, closeReason);
        }

        connections.clear();
        SvgCore.getLogger().info("[ConnectionManager] Disconnected all clients");
    }
}
