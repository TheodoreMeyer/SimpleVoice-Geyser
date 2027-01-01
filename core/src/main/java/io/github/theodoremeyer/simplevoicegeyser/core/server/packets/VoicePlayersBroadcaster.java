package io.github.theodoremeyer.simplevoicegeyser.core.server.packets;

import io.github.theodoremeyer.simplevoicegeyser.core.SvgCore;
import io.github.theodoremeyer.simplevoicegeyser.core.api.sender.SvgPlayer;
import io.github.theodoremeyer.simplevoicegeyser.core.server.connection.SvgConnection;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.UUID;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Broadcasts the online player roster so web clients can show Adjust Volumes rows.
 */
public final class VoicePlayersBroadcaster {

    private VoicePlayersBroadcaster() {}

    /**
     * Send a personalized {@code voice_players} packet to every authenticated websocket
     * (each client excludes its own UUID).
     */
    public static void broadcast() {
        for (SvgConnection connection : SvgCore.getConnectionManager().getAll()) {
            sendTo(connection);
        }
    }

    /**
     * Send the current roster to one connection (excluding that client's UUID).
     *
     * @param connection target websocket client
     */
    public static void sendTo(SvgConnection connection) {
        if (connection == null) {
            return;
        }
        synchronized (connection) {
            var players = SvgCore.getPlayerManager().getAllPlayers();
            var nearby = nearbyFor(connection.getUuid(), players);
            connection.setNearbySnapshot(nearby);
            connection.sendJson(buildPacket(connection.getUuid(), players, nearby));
        }
    }

    public static void refreshNearby(SvgPlayer player) {
        var connection = SvgCore.getConnectionManager().get(player.getUniqueId());
        if (connection == null || !connection.isAuthenticated()) return;
        synchronized (connection) {
            var players = SvgCore.getPlayerManager().getAllPlayers();
            var nearby = nearbyFor(connection.getUuid(), players);
            if (!nearby.equals(connection.getNearbySnapshot())) {
                connection.setNearbySnapshot(nearby);
                connection.sendJson(buildPacket(connection.getUuid(), players, nearby));
            }
        }
    }

    private static Map<UUID, Boolean> nearbyFor(UUID receiver, Collection<SvgPlayer> players) {
        var result = new HashMap<UUID, Boolean>();
        var bridge = SvgCore.getBridge();
        var api = bridge == null ? null : bridge.getVcServerApi();
        var owner = SvgCore.getPlayerManager().getPlayer(receiver);
        if (api == null || owner == null) return result;
        double distance = api.getVoiceChatDistance();
        for (var player : players) {
            if (receiver.equals(player.getUniqueId())) continue;
            Boolean inRange = inRange(owner.getCachedPosition(), player.getCachedPosition(), distance);
            if (inRange == null) continue;
            var web = SvgCore.getConnectionManager().get(player.getUniqueId());
            var voice = api.getConnectionOf(player.getUniqueId());
            boolean connected = (web != null && web.isAuthenticated()) || (voice != null && voice.isConnected());
            result.put(player.getUniqueId(), inRange && connected);
        }
        return result;
    }

    static Boolean inRange(SvgPlayer.PositionSnapshot a, SvgPlayer.PositionSnapshot b, double distance) {
        if (a == null || b == null || a.world() == null || b.world() == null
                || !Double.isFinite(distance) || distance <= 0
                || !Double.isFinite(a.x()) || !Double.isFinite(a.y()) || !Double.isFinite(a.z())
                || !Double.isFinite(b.x()) || !Double.isFinite(b.y()) || !Double.isFinite(b.z())) return null;
        if (!Objects.equals(a.world(), b.world())) return false;
        double dx = a.x() - b.x(), dy = a.y() - b.y(), dz = a.z() - b.z();
        return dx * dx + dy * dy + dz * dz <= distance * distance;
    }

    static JSONObject buildPacket(UUID excludeUuid) {
        return buildPacket(excludeUuid, SvgCore.getPlayerManager().getAllPlayers());
    }

    static JSONObject buildPacket(UUID excludeUuid, Collection<SvgPlayer> onlinePlayers) {
        return buildPacket(excludeUuid, onlinePlayers, Map.of());
    }

    static JSONObject buildPacket(UUID excludeUuid, Collection<SvgPlayer> onlinePlayers, Map<UUID, Boolean> nearby) {
        JSONArray players = new JSONArray();
        String selfSkin = null;
        for (SvgPlayer player : onlinePlayers) {
            if (excludeUuid != null && excludeUuid.equals(player.getUniqueId())) {
                selfSkin = player.getSkin();
                continue;
            }
            JSONObject entry = new JSONObject();
            entry.put("uuid", player.getUniqueId().toString());
            entry.put("name", player.getName());
            if (nearby.containsKey(player.getUniqueId())) entry.put("nearby", nearby.get(player.getUniqueId()));
            String skin = player.getSkin();
            if (skin != null) {
                entry.put("skin", skin);
            }
            players.put(entry);
        }
        JSONObject packet = new JSONObject();
        packet.put("type", "voice_players");
        packet.put("players", players);
        if (selfSkin != null) {
            packet.put("selfSkin", selfSkin);
        }
        return packet;
    }
}
