package io.github.theodoremeyer.simplevoicegeyser.core.server.packets;

import de.maxhenkel.voicechat.api.Group;
import de.maxhenkel.voicechat.api.VoicechatConnection;
import io.github.theodoremeyer.simplevoicegeyser.common.ConnectionStates;
import io.github.theodoremeyer.simplevoicegeyser.common.auth.ProxyAuthToken;
import io.github.theodoremeyer.simplevoicegeyser.core.SvgCore;
import io.github.theodoremeyer.simplevoicegeyser.core.api.sender.SvgPlayer;
import io.github.theodoremeyer.simplevoicegeyser.core.server.connection.SvgConnection;
import io.github.theodoremeyer.simplevoicegeyser.core.server.connection.auth.AuthException;
import io.github.theodoremeyer.simplevoicegeyser.core.server.connection.auth.AuthResponse;
import io.github.theodoremeyer.simplevoicegeyser.core.server.connection.auth.ConnectionAuthenticator;
import io.github.theodoremeyer.simplevoicegeyser.core.server.connection.auth.PendingJoinWaiter;
import io.github.theodoremeyer.simplevoicegeyser.core.server.connection.compatibility.ClientCompatibilityResult;
import io.github.theodoremeyer.simplevoicegeyser.core.server.connection.compatibility.ClientCompatibilityValidator;
import io.github.theodoremeyer.simplevoicegeyser.core.server.connection.compatibility.ClientIdentity;
import io.github.theodoremeyer.simplevoicegeyser.core.server.connection.compatibility.ClientTypePolicy;
import io.github.theodoremeyer.simplevoicegeyser.core.server.servlets.JettyWebSocket;
import org.eclipse.jetty.websocket.api.Session;
import org.json.JSONObject;

import java.time.Duration;
import java.util.UUID;

/**
 * Starts the voice session for a socket whose login ticket was already redeemed at the upgrade.
 */
public final class SessionJoin {

    private SessionJoin() {}

    public static void start(JettyWebSocket socket, ConnectionAuthenticator.Redeemed ticket) {
        ProxyAuthToken.Claims claims = ticket.claims();

        SvgCore.getLogger().debug("WebSocket: Join attempt #"
                + socket.addJoinAttempt() + " from "
                + socket.getSession().getRemoteAddress());

        JSONObject clientInfo = new JSONObject().put("clientType", new JSONObject()
                .put("type", claims.clientType())
                .put("serverVersion", claims.clientVersion())
                .put("serverBuild", claims.clientBuild()));
        boolean requireLatest = Boolean.TRUE.equals(SvgCore.getConfig().REQUIRE_LATEST.get());
        ClientCompatibilityResult compatibility = ClientCompatibilityValidator.validate(
                clientInfo,
                SvgCore.VERSION,
                ClientTypePolicy.fromConfig(SvgCore.getConfig()),
                requireLatest
        );

        if (!compatibility.accepted()) {
            SvgCore.getLogger().debug(
                    "WebSocket: Join rejected by compatibility gate reason="
                            + compatibility.closeReason()
            );
            socket.sendRaw(ConnectionStates.MessageType.ERROR, compatibility.message(), false);
            closeCompatibilityFailure(socket, compatibility);
            return;
        }

        ClientIdentity clientIdentity = compatibility.identity();
        SvgCore.getLogger().debug(
                "WebSocket: Join compatibility accepted client="
                        + clientIdentity.toLogString()
        );

        String username = claims.username();
        AuthResponse response = JettyWebSocket.AUTHENTICATOR.admit(
                claims.uuid(),
                username,
                ticket.proxied()
        );
        if (!response.success()) {
            socket.sendRaw(
                    ConnectionStates.MessageType.ERROR,
                    "Authentication failed: " + response.message(),
                    true
            );
            closeSession(socket, ConnectionStates.DisconnectCodes.FATAL_ERROR.getCode(), "auth_rejected");
            return;
        }

        if (response.isPending()) {
            beginPendingJoin(socket, response.uuid(), username, clientIdentity);
            return;
        }

        completeJoin(socket, response.uuid(), response.player(), username, clientIdentity);
    }

    private static void beginPendingJoin(
            JettyWebSocket socket,
            UUID uuid,
            String username,
            ClientIdentity clientIdentity
    ) {
        int timeoutSeconds = Math.max(1, SvgCore.getConfig().VC_TIMEOUT.get());

        socket.setPendingJoinUuid(uuid);

        boolean alreadyOnline = SvgCore.getPlayerManager().getPlayer(uuid) != null
                || SvgCore.getPlayerManager().findOnlineByUsername(username) != null;
        String status = alreadyOnline
                ? "Waiting for voice chat... (" + timeoutSeconds + "s)"
                : "Waiting for you to join Minecraft... (" + timeoutSeconds + "s)";

        socket.sendRaw(
                ConnectionStates.MessageType.STATUS,
                status,
                false,
                true,
                timeoutSeconds
        );

        SvgCore.getLogger().info(
                "[WebSocket] Pending join for " + username
                        + " (" + uuid + "); waiting up to " + timeoutSeconds + "s"
                        + (alreadyOnline ? " for voice chat (player already online)." : " for Minecraft.")
        );

        SvgCore.getPendingJoinWaiter()
                .waitForReady(uuid, Duration.ofSeconds(timeoutSeconds), socket)
                .whenComplete((ready, error) -> {
                    socket.clearPendingJoinUuid(uuid);

                    if (socket.getSession() == null || !socket.getSession().isOpen()) {
                        return;
                    }
                    if (socket.getConnection() != null) {
                        return;
                    }

                    if (error instanceof PendingJoinWaiter.JoinWaitExpiredException) {
                        SvgCore.getLogger().warning(
                                "[WebSocket] Fatal join timeout for " + username
                                        + " uuid=" + uuid
                                        + " reason=join_wait_expired"
                        );
                        socket.sendRaw(
                                ConnectionStates.MessageType.ERROR,
                                "You did not join the Minecraft server in time. Join the game, then try again.",
                                true
                        );
                        closeSession(
                                socket,
                                ConnectionStates.DisconnectCodes.TIMEOUT.getCode(),
                                "join_wait_expired"
                        );
                        return;
                    }

                    if (error != null) {
                        SvgCore.getLogger().debug(
                                "WebSocket: Pending join cancelled for " + uuid + ": " + error.getMessage()
                        );
                        return;
                    }

                    if (ready == null) {
                        return;
                    }

                    if (ready.rejected()) {
                        SvgCore.getLogger().warning(
                                "[WebSocket] Fatal auth reject for " + username
                                        + " uuid=" + uuid
                                        + " reason=" + ready.failureMessage()
                        );
                        socket.sendRaw(
                                ConnectionStates.MessageType.ERROR,
                                "Authentication failed: " + ready.failureMessage(),
                                true
                        );
                        closeSession(
                                socket,
                                ConnectionStates.DisconnectCodes.FATAL_ERROR.getCode(),
                                "auth_rejected"
                        );
                        return;
                    }

                    completeJoin(socket, ready.uuid(), ready.player(), username, clientIdentity);
                });
    }

    private static void completeJoin(
            JettyWebSocket socket,
            UUID uuid,
            SvgPlayer player,
            String username,
            ClientIdentity clientIdentity
    ) {
        if (socket.getConnection() != null) {
            return;
        }

        SvgConnection connection = SvgCore.getConnectionManager().connect(
                socket.getSession(),
                player,
                socket.getSessionNegotiation(),
                clientIdentity
        );

        socket.setConnection(connection);

        try {
            connection.authenticate();
        } catch (AuthException e) {
            SvgCore.getLogger().debug(
                    "WebSocket: Failed to authenticate voice connection",
                    e
            );

            connection.sendFatal(
                    "Failed to initialize voice chat.",
                    ConnectionStates.DisconnectCodes.FATAL_ERROR.getCode(),
                    "voice_init_failure"
            );
            return;
        }

        VoicechatConnection vcConnection =
                SvgCore.getBridge().getVcServerApi().getConnectionOf(uuid);

        if (SvgCore.getConfig().DEFAULT_GROUP_ENABLED.get() && vcConnection != null) {

            boolean forceDefaultGroup =
                    SvgCore.getConfig().DEFAULT_GROUP_FORCE_ON_WEB_JOIN.get();

            boolean alreadyInGroup =
                    vcConnection.isInGroup() && vcConnection.getGroup() != null;

            if (!alreadyInGroup || forceDefaultGroup) {
                SvgCore.getGroupManager().createGroup(
                        player,
                        "Svg",
                        SvgCore.getConfig().DEFAULT_GROUP_PASSWORD.get(),
                        Group.Type.OPEN,
                        false,
                        true
                );
            } else {
                SvgCore.getLogger().debug(
                        "WebSocket: Preserving existing group for "
                                + uuid
                                + " on web join"
                );
            }
        }

        player.sendMessage(SvgCore.getPrefix() + "Connected!");

        // Include uuid/username so the web UI can resolve Bedrock/Floodgate skins
        // without a Mojang name lookup (dotted Floodgate names ? Steve on mc-heads).
        JSONObject connectedStatus = new JSONObject();
        connectedStatus.put("type", ConnectionStates.MessageType.STATUS.getJsonString());
        connectedStatus.put(
                "message",
                "Connected as " + connection.getPlayer().getName() + "."
        );
        connectedStatus.put("fatal", false);
        connectedStatus.put("uuid", connection.getUuid().toString());
        connectedStatus.put("username", connection.getPlayer().getName());
        connection.sendJson(connectedStatus);

        VoicePlayersBroadcaster.broadcast();
        GroupsBroadcaster.sendTo(connection);

        SvgCore.getLogger().info(
                "[WebSocket] "
                        + connection.getPlayer().getName()
                        + " authenticated."
        );
    }

    private static void closeCompatibilityFailure(JettyWebSocket socket, ClientCompatibilityResult compatibility) {
        closeSession(socket, compatibility.closeCode(), compatibility.closeReason());
    }

    private static void closeSession(JettyWebSocket socket, int code, String reason) {
        Session session = socket.getSession();

        if (session == null || !session.isOpen()) {
            return;
        }

        try {
            session.close(code, reason);
        } catch (Exception ignored) {
        }
    }
}
