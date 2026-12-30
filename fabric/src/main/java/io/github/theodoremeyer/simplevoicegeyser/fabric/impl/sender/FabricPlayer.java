package io.github.theodoremeyer.simplevoicegeyser.fabric.impl.sender;

import io.github.theodoremeyer.simplevoicegeyser.core.SvgCore;
import io.github.theodoremeyer.simplevoicegeyser.core.api.sender.SvgPlayer;
import io.github.theodoremeyer.simplevoicegeyser.fabric.SvgMod;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.UUID;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicReference;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

public class FabricPlayer extends SvgPlayer {

    private final ServerPlayer player;
    private final AtomicReference<PositionSnapshot> cachedPosition = new AtomicReference<>();

    public void refreshPosition() {
        cachedPosition.set(new PositionSnapshot(player.level().dimension().toString(), player.getX(), player.getY(), player.getZ()));
    }

    @Override
    public PositionSnapshot getCachedPosition() {
        return cachedPosition.get();
    }

    public boolean isOnline = true;

    public FabricPlayer(ServerPlayer player) {
        this.player = player;
    }

    public void refreshSkin() {
        String url = null;
        try {
            var properties = player.getGameProfile().properties().get("textures");
            if (!properties.isEmpty()) {
                String encoded = properties.iterator().next().value();
                JSONObject data = new JSONObject(new String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8));
                JSONObject textures = data.optJSONObject("textures");
                JSONObject skin = textures == null ? null : textures.optJSONObject("SKIN");
                if (skin != null) {
                    url = skin.optString("url", null);
                }
            }
        } catch (IllegalArgumentException | org.json.JSONException ignored) {
        }
        updateSkin(url);
    }

    @Override
    public UUID getUniqueId() {
        return player.getUUID();
    }

    @Override
    public boolean hasPermission(String permission) {
        try {
            return SvgMod.getLuckPerms().hasPermission(player, permission);
        } catch (Exception e) {
            SvgCore.getLogger().error("[Permissions] Unable to determine permission for '" + permission + "', defaulting to true.");
            SvgCore.getLogger().error("[Permissions] This may be caused by LuckPerms not being installed or an internal error. Please check your logs for more details.", e);
            return true;
        }
    }

    @SuppressWarnings("resource")
    @Override
    public void chat(String message) {
        player.level().getServer().getPlayerList().broadcastSystemMessage(
                Component.literal("<" + getName() + "> " + message),
                false
        );
    }

    @Override
    public boolean isOnline() {
        return isOnline;
    }



    @Override
    public Object getPlayer() {
        return player;
    }

    @Override
    public void sendMessage(String message) {
        if (player.level().getServer().isSameThread()) {
            if (isOnline) {
                player.sendSystemMessage(Component.literal(message));
            }
            return;
        }

        player.level().getServer().execute(() -> {
            if (isOnline) {
                player.sendSystemMessage(Component.literal(message));
            }
        });
    }

    @Override
    public String getName() {
        return player.getName().getString();
    }

    @Override
    public Double getCachedLookYaw() {
        return (double) player.getYRot();
    }
}
