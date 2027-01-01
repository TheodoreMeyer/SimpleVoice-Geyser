package io.github.theodoremeyer.simplevoicegeyser.core.server.packets;

import de.maxhenkel.voicechat.api.Group;
import io.github.theodoremeyer.simplevoicegeyser.core.SvgCore;
import io.github.theodoremeyer.simplevoicegeyser.core.api.sender.SvgPlayer;
import io.github.theodoremeyer.simplevoicegeyser.core.managers.GroupManager;
import io.github.theodoremeyer.simplevoicegeyser.core.server.connection.SvgConnection;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Broadcasts the SVC group list so web clients can join/leave groups.
 */
public final class GroupsBroadcaster {

    private static final long DEBOUNCE_MS = 150L;
    private static final ScheduledExecutorService DEBOUNCE =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "svg-groups-broadcast");
                t.setDaemon(true);
                return t;
            });
    private static final AtomicReference<ScheduledFuture<?>> pending = new AtomicReference<>();

    private GroupsBroadcaster() {}

    /**
     * Send a personalized {@code groups} packet to every authenticated websocket.
     * Coalesces rapid SVC membership events so the web UI still updates promptly
     * without flooding every connection.
     */
    public static void broadcast() {
        ScheduledFuture<?> next = DEBOUNCE.schedule(
                GroupsBroadcaster::broadcastNow,
                DEBOUNCE_MS,
                TimeUnit.MILLISECONDS
        );
        ScheduledFuture<?> previous = pending.getAndSet(next);
        if (previous != null) {
            previous.cancel(false);
        }
    }

    private static void broadcastNow() {
        GroupManager manager = SvgCore.getGroupManager();
        if (manager == null || SvgCore.getConnectionManager() == null) {
            return;
        }
        for (SvgConnection connection : SvgCore.getConnectionManager().getAll()) {
            sendTo(connection);
        }
    }

    /**
     * Send the current group list to one connection (with that client's membership).
     *
     * @param connection target websocket client
     */
    public static void sendTo(SvgConnection connection) {
        if (connection == null || !connection.isAuthenticated()) {
            return;
        }
        connection.sendJson(buildPacket(connection.getPlayer()));
    }

    static JSONObject buildPacket(SvgPlayer player) {
        GroupManager manager = SvgCore.getGroupManager();
        JSONArray groups = new JSONArray();

        if (manager != null) {
            for (Group group : manager.getGroups()) {
                if (group == null || group.getName() == null) {
                    continue;
                }
                JSONObject entry = new JSONObject();
                entry.put("name", group.getName());
                entry.put("type", typeName(group));
                entry.put("hasPassword", manager.hasPassword(group));
                groups.put(entry);
            }
        }

        JSONObject packet = new JSONObject();
        packet.put("type", "groups");
        packet.put("groups", groups);

        String current = null;
        if (manager != null && player != null) {
            current = manager.getJoinedGroupName(player).orElse(null);
        }
        packet.put("current", current != null ? current : JSONObject.NULL);

        JSONArray members = new JSONArray();
        String currentType = null;
        boolean currentHasPassword = false;
        if (manager != null && current != null) {
            Group currentGroup = manager.getGroup(current);
            if (currentGroup != null) {
                currentType = typeName(currentGroup);
                currentHasPassword = manager.hasPassword(currentGroup);
            }
            UUID self = player != null ? player.getUniqueId() : null;
            for (SvgPlayer member : manager.getMembers(current)) {
                members.put(memberEntry(member, self));
            }
        }
        packet.put("members", members);
        packet.put("currentType", currentType != null ? currentType : JSONObject.NULL);
        packet.put("currentHasPassword", currentHasPassword);
        return packet;
    }

    static JSONObject memberEntry(SvgPlayer member, UUID self) {
        JSONObject entry = new JSONObject();
        entry.put("uuid", member.getUniqueId().toString());
        entry.put("name", member.getName());
        String skin = member.getSkin();
        if (skin != null) {
            entry.put("skin", skin);
        }
        entry.put("self", self != null && self.equals(member.getUniqueId()));
        return entry;
    }

    private static String typeName(Group group) {
        Group.Type type = group.getType();
        if (type == null) {
            return "OPEN";
        }
        // SVC wraps types; identity compare first (String.valueOf prints GROUP$TYPE$1@…)
        if (type == Group.Type.NORMAL) {
            return "NORMAL";
        }
        if (type == Group.Type.ISOLATED) {
            return "ISOLATED";
        }
        if (type == Group.Type.OPEN) {
            return "OPEN";
        }
        if (type instanceof Enum<?> enumType) {
            return enumType.name().toUpperCase(Locale.ROOT);
        }
        String raw = String.valueOf(type);
        if (raw.contains("@") || raw.contains("$")) {
            return "OPEN";
        }
        return raw.toUpperCase(Locale.ROOT);
    }
}
