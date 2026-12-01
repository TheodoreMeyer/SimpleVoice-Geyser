package io.github.theodoremeyer.simplevoicegeyser.core.geyser;

import io.github.theodoremeyer.simplevoicegeyser.core.SvgCore;
import org.geysermc.cumulus.form.Form;
import org.geysermc.floodgate.api.FloodgateApi;
import org.geysermc.geyser.api.GeyserApi;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Hook with Geyser MC
 */
public final class GeyserHook {

    private static FormHandler formHandler = null;

    /**
     * Block class from being made, as it is static util
     */
    private GeyserHook() {}

    /**
     * Whether Geyser is enabled in some form
     * @return geyser enabled
     */
    public static boolean isEnabled() {
        boolean enabled = isFloodgate();

        if (isGeyser()) enabled = true;

        return enabled;
    }

    /**
     * Is Geyser-Spigot Enabled
     * @return if its enabled
     */
    public static boolean isGeyser() {
        return SvgCore.getPlatform().isDependencyEnabled("Geyser-Spigot");
    }

    /**
     * Is Floodgate active
     * @return if its enabled
     */
    public static boolean isFloodgate() {
        return SvgCore.getPlatform().isDependencyEnabled("floodgate");
    }

    /**
     * Floodgate username prefix from Floodgate's config (default {@code "."}).
     * Returns {@code "."} when Floodgate is not loaded so callers can still strip the common case.
     *
     * @return non-null prefix (may be empty if Floodgate disabled the prefix)
     */
    public static String getFloodgateUsernamePrefix() {
        if (!isFloodgate()) {
            return ".";
        }
        try {
            String prefix = FloodgateApi.getInstance().getPlayerPrefix();
            return prefix != null ? prefix : ".";
        } catch (Throwable ignored) {
            return ".";
        }
    }

    /**
     * Whether Floodgate reports this UUID as a Floodgate (Bedrock) player.
     * Returns {@code false} when Floodgate is not loaded or the lookup fails.
     *
     * @param uuid player uuid
     * @return true if Floodgate recognizes the player
     */
    public static boolean isFloodgatePlayer(UUID uuid) {
        if (uuid == null || !isFloodgate()) {
            return false;
        }
        try {
            return FloodgateApi.getInstance().isFloodgatePlayer(uuid);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * is the Player Bedrock
     * @param uuid the player's uuid
     * @return whether the player is bedrock
     */
    public static Boolean isBedrock(UUID uuid) {

        if (isFloodgate()) {
            return isFloodgatePlayer(uuid);
        } else if (isGeyser()) {
            return GeyserApi.api().isBedrockPlayer(uuid);
        } else {
            return null;
        }
    }

    /**
     * Layer for sending Forms to bedrock players.
     * @param uuid player's uuid
     * @param form the form
     */
    public static void sendForm(UUID uuid, Form form) {
        Boolean bedrock = isBedrock(uuid);

        if (bedrock == null || !bedrock) return;

        if (isFloodgate()) {
            FloodgateApi.getInstance().sendForm(uuid, form);
        } else if (isGeyser()) {
            GeyserApi.api().sendForm(uuid, form);
        }
    }

    //FORMS

    /**
     * Get The FormHandler
     * @return {@link FormHandler}
     */
    @Nullable
    public static FormHandler getFormHandler() {
        return formHandler;
    }

    /**
     * Create the {@link FormHandler} if it does not exist
     */
    public static void createFormHandler() {
        if (formHandler == null) {
            formHandler = new FormHandler(SvgCore.getGroupManager());
        }
    }
}
