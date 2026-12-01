package io.github.theodoremeyer.simplevoicegeyser.core.server.packets;

import io.github.theodoremeyer.simplevoicegeyser.common.ConnectionStates;
import io.github.theodoremeyer.simplevoicegeyser.common.auth.AuthRateLimiter;
import io.github.theodoremeyer.simplevoicegeyser.core.SvgCore;
import io.github.theodoremeyer.simplevoicegeyser.core.api.sender.SvgPlayer;
import io.github.theodoremeyer.simplevoicegeyser.core.server.servlets.JettyWebSocket;
import org.json.JSONObject;

import java.time.Duration;
import java.util.Locale;

/**
 * Web client request to join an existing SVC group.
 */
public class JoinGroupPacket implements Packet {

    /** Max wrong-password attempts per player+group before a short lockout. */
    private static final AuthRateLimiter GROUP_PASSWORD_LIMITER = new AuthRateLimiter(
            5,
            Duration.ofMinutes(2),
            Duration.ofMinutes(5),
            null
    );

    /** Packet handler constructor for registration. */
    public JoinGroupPacket() {}

    @Override
    public String getType() {
        return "join_group";
    }

    @Override
    public void handle(JettyWebSocket socket, JSONObject json) {
        if (socket.getConnection() == null || !socket.getConnection().isAuthenticated()) {
            socket.sendRaw(
                    ConnectionStates.MessageType.ERROR,
                    "Access Denied: Not authenticated.",
                    false
            );
            return;
        }

        SvgPlayer player = socket.getConnection().getPlayer();
        if (player == null) {
            socket.getConnection().sendError("You must be in Minecraft to join a group.", false);
            return;
        }

        String name = json.optString("name", "").trim();
        if (name.isEmpty()) {
            socket.getConnection().sendError("Group name is required.", false);
            return;
        }

        String password = json.has("password") ? json.optString("password", "") : "";
        if (password != null && password.isEmpty()) {
            password = null;
        }

        String attemptKey = player.getUniqueId() + ":" + name.toLowerCase(Locale.ROOT);
        if (!GROUP_PASSWORD_LIMITER.allow(attemptKey)) {
            socket.getConnection().sendError(
                    "Too many failed group password attempts. Try again later.",
                    false
            );
            GroupsBroadcaster.sendTo(socket.getConnection());
            return;
        }

        boolean ok = SvgCore.getGroupManager().joinGroup(player, name, password);
        if (!ok) {
            GROUP_PASSWORD_LIMITER.recordFailure(attemptKey);
            socket.getConnection().sendError(
                    "Could not join group. Check the name and password.",
                    false
            );
            GroupsBroadcaster.sendTo(socket.getConnection());
            return;
        }

        GROUP_PASSWORD_LIMITER.reset(attemptKey);
        socket.getConnection().sendStatus("Joined group: " + name);
        // joinGroup already broadcasts; ensure this client has a fresh list
        GroupsBroadcaster.sendTo(socket.getConnection());
    }
}
