package io.github.theodoremeyer.simplevoicegeyser.core.api.sender;

import java.util.UUID;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import io.github.theodoremeyer.simplevoicegeyser.core.SvgCore;
import io.github.theodoremeyer.simplevoicegeyser.core.server.packets.GroupsBroadcaster;
import io.github.theodoremeyer.simplevoicegeyser.core.server.packets.VoicePlayersBroadcaster;

/**
 * Class to 'represent' a player across multiple platforms
 */
public abstract class SvgPlayer extends Sender {
    public record PositionSnapshot(String world, double x, double y, double z) {}

    public PositionSnapshot getCachedPosition() {
        return null;
    }

    private final AtomicReference<String> skin = new AtomicReference<>();

    public String getSkin() {
        return skin.get();
    }

    protected void updateSkin(String textureUrl) {
        String next = SkinTexture.fromUrl(textureUrl);
        String previous = skin.getAndSet(next);
        if (!Objects.equals(previous, next) && SvgCore.getPlayerManager() != null
                && SvgCore.getPlayerManager().getPlayer(getUniqueId()) == this) {
            VoicePlayersBroadcaster.broadcast();
            GroupsBroadcaster.broadcast();
        }
    }

    /**
     * Create a representation of a player
     */
    public SvgPlayer() {}

    /**
     * Get the Player's UUID
     * @return player's uuid
     */
    public abstract UUID getUniqueId();

    /**
     * Does the player have a permission
     * please return true if unable to get whether they can or not,
     *            then log to console that you did that.
     * @param permission the permission to check
     * @return whether they have it
     */
    public abstract boolean hasPermission(String permission);

    /**
     * Have the player chat to everyone
     * @param message the message to chat
     */
    public abstract void chat(String message);

    /**
     * Is the player online
     * @return whether they are online
     */
    public abstract boolean isOnline();

    /**
     * Allows to get the Platform's player instance if needed
     * @return the Player
     */
    public abstract Object getPlayer();

    /**
     * Cached look yaw (degrees) for spatial audio, refreshed on the platform's
     * entity/region thread. Safe to read from audio/Jetty threads.
     * @return yaw in degrees, or {@code null} if unavailable
     */
    public Double getCachedLookYaw() {
        return null;
    }
}
