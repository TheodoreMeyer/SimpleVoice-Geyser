package io.github.theodoremeyer.simplevoicegeyser.core.managers;

import io.github.theodoremeyer.simplevoicegeyser.core.SvgCore;
import io.github.theodoremeyer.simplevoicegeyser.core.api.sender.SvgPlayer;
import io.github.theodoremeyer.simplevoicegeyser.core.geyser.GeyserHook;
import io.github.theodoremeyer.simplevoicegeyser.core.proxy.ProxyControlClient;
import io.github.theodoremeyer.simplevoicegeyser.core.server.connection.ConnectionStates;
import io.github.theodoremeyer.simplevoicegeyser.core.server.connection.SvgConnection;
import io.github.theodoremeyer.simplevoicegeyser.core.server.packets.GroupsBroadcaster;
import io.github.theodoremeyer.simplevoicegeyser.core.server.packets.VoicePlayersBroadcaster;
import org.checkerframework.checker.nullness.qual.Nullable;

import java.util.Collection;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Platform independent Player system
 */
public final class PlayerManager {

    /**
     * Create the player manager
     */
    public PlayerManager() {}

    //PLAYER CACHE
    /**
     * Players by UUID
     */
    public final Map<UUID, SvgPlayer> players = new ConcurrentHashMap<>();

    /**
     * Players by name
     */
    public final Map<String, SvgPlayer> playersByName = new ConcurrentHashMap<>();

    //Get Players
    /**
     * Get a player by uuid
     * @param uuid player's uuid
     * @return SvgPlayer the player
     */
    @Nullable
    public SvgPlayer getPlayer(UUID uuid) {
        return players.get(uuid);
    }

    /**
     * Get a player by name
     * @param name player's name
     * @return SvgPlayer: the player
     */
    @Nullable
    public SvgPlayer getPlayer(String name) {
        return playersByName.get(name);
    }

    /**
     * Find an online player by username, ignoring case and an optional Floodgate username prefix.
     * Prefers an exact / same-prefix match before stripping the prefix so {@code steve} resolves
     * to {@code Steve} when both {@code Steve} and {@code .Steve} are online.
     * Used when accounts.json UUID is stale but the Bedrock player is already on the server.
     *
     * @param username login / stored username
     * @return online player or null
     */
    @Nullable
    public SvgPlayer findOnlineByUsername(String username) {
        if (username == null || username.isBlank()) {
            return null;
        }
        String trimmed = username.trim();
        SvgPlayer exact = playersByName.get(trimmed);
        if (exact != null) {
            return exact;
        }

        String lower = trimmed.toLowerCase(Locale.ROOT);
        String prefix = GeyserHook.getFloodgateUsernamePrefix();
        if (prefix == null) {
            prefix = ".";
        }

        // Pass 1: case-insensitive exact (keeps Floodgate prefix as typed).
        for (Map.Entry<String, SvgPlayer> entry : playersByName.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(trimmed)) {
                return entry.getValue();
            }
        }

        // Pass 2: strip Floodgate prefix on both sides, then compare.
        if (!prefix.isEmpty()) {
            String queryCore = stripUsernamePrefix(lower, prefix);
            for (Map.Entry<String, SvgPlayer> entry : playersByName.entrySet()) {
                String onlineLower = entry.getKey().toLowerCase(Locale.ROOT);
                if (stripUsernamePrefix(onlineLower, prefix).equals(queryCore)) {
                    return entry.getValue();
                }
            }
        }
        return null;
    }

    private static String stripUsernamePrefix(String nameLower, String prefix) {
        if (prefix.isEmpty()) {
            return nameLower;
        }
        String prefixLower = prefix.toLowerCase(Locale.ROOT);
        if (nameLower.startsWith(prefixLower) && nameLower.length() > prefixLower.length()) {
            return nameLower.substring(prefixLower.length());
        }
        return nameLower;
    }

    /**
     * Get a Collection of all online players
     * @return players
     */
    public Collection<SvgPlayer> getAllPlayers() {
        return Collections.unmodifiableCollection(players.values());
    }

    // Add/Remove Players
    /**
     * Add a player
     * @param player the player to add
     */
    public void addPlayer(SvgPlayer player) {
        addPlayer(player, true);
    }

    /**
     * Add a player, optionally deferring web roster broadcasts (e.g. bulk seed on enable).
     * @param player the player to add
     * @param broadcast whether to push voice_players / groups to web clients
     */
    public void addPlayer(SvgPlayer player, boolean broadcast) {
        players.put(player.getUniqueId(), player);
        playersByName.put(player.getName(), player);
        SvgCore.getPendingJoinWaiter().notifyPlayerJoined(player.getUniqueId());
        if (broadcast) {
            VoicePlayersBroadcaster.broadcast();
            GroupsBroadcaster.broadcast();
        }
    }

    /**
     * remove a player
     * Used when player leaves server
     * @param player the player to remove
     * @return completion of the asynchronous proxy-state check and connection handling
     */
    public CompletableFuture<Void> removePlayer(SvgPlayer player) {
        UUID uuid = player.getUniqueId();
        SvgConnection connection = SvgCore.getConnectionManager().get(uuid);

        players.remove(uuid, player);
        playersByName.remove(player.getName(), player);
        VoicePlayersBroadcaster.broadcast();
        GroupsBroadcaster.broadcast();

        return ProxyControlClient.updatePlayerState(uuid, player.getName(), false)
                .thenAccept(proxyState -> {
                    // A reconnect may have replaced this player's voice connection while the request was pending.
                    if (SvgCore.getConnectionManager().get(uuid) != connection) {
                        return;
                    }

                    if (proxyState.changingServer()) {
                        if (connection != null) {
                            connection.sendStatus("Changing server");
                        }
                        return;
                    }

                    SvgCore.getConnectionManager().disconnect(
                            uuid,
                            ConnectionStates.DisconnectCodes.PLAYER_LEAVE.getCode(),
                            "Player left the game."
                    );
                });
    }

    // Is Player Online
    /**
     * If a player is online, by name
     * @param name the player's name
     * @return whether the player is online or not
     */
    public boolean isPlayerOnline(String name) {
        return playersByName.containsKey(name);
    }

    /**
     * If a player is online, by uuid
     * @param uuid player's uuid
     * @return whether the player is online or not
     */
    public boolean isPlayerOnline(UUID uuid) {
        return players.containsKey(uuid);
    }
}
