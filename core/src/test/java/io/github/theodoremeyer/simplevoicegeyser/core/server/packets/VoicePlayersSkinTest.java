package io.github.theodoremeyer.simplevoicegeyser.core.server.packets;

import io.github.theodoremeyer.simplevoicegeyser.core.api.sender.SvgPlayer;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class VoicePlayersSkinTest {
    @Test
    void includesOnlyOtherPlayersAndClearsMissingSkins() {
        Player self = new Player("self", "abc");
        Player other = new Player("other", "def");
        var packet = VoicePlayersBroadcaster.buildPacket(self.id, List.of(self, other));
        assertEquals("abc", packet.getString("selfSkin"));
        assertEquals(1, packet.getJSONArray("players").length());
        assertEquals("def", packet.getJSONArray("players").getJSONObject(0).getString("skin"));
        self.skin = null;
        other.skin = null;
        packet = VoicePlayersBroadcaster.buildPacket(self.id, List.of(self, other));
        assertFalse(packet.has("selfSkin"));
        assertFalse(packet.getJSONArray("players").getJSONObject(0).has("skin"));
    }

    @Test
    void groupMemberPreservesSelfAndOmitsUnavailableSkin() {
        Player self = new Player("self", "abc");
        var entry = GroupsBroadcaster.memberEntry(self, self.id);
        assertTrue(entry.getBoolean("self"));
        assertEquals("abc", entry.getString("skin"));
        self.skin = null;
        entry = GroupsBroadcaster.memberEntry(self, self.id);
        assertTrue(entry.getBoolean("self"));
        assertFalse(entry.has("skin"));
    }

    @Test
    void nearbyFlagsArePersonalizedAndDoNotChangeRosterOrSelfSkin() {
        Player self = new Player("self", "abc");
        Player other = new Player("other", "def");
        var packet = VoicePlayersBroadcaster.buildPacket(self.id, List.of(self, other), Map.of(other.id, true));
        assertEquals("abc", packet.getString("selfSkin"));
        assertEquals(1, packet.getJSONArray("players").length());
        assertTrue(packet.getJSONArray("players").getJSONObject(0).getBoolean("nearby"));
        packet = VoicePlayersBroadcaster.buildPacket(other.id, List.of(self, other), Map.of(self.id, false));
        assertFalse(packet.getJSONArray("players").getJSONObject(0).getBoolean("nearby"));
        packet = VoicePlayersBroadcaster.buildPacket(self.id, List.of(self, other), Map.of());
        assertFalse(packet.getJSONArray("players").getJSONObject(0).has("nearby"));
    }

    private static class Player extends SvgPlayer {
        final UUID id = UUID.randomUUID();
        final String name;
        String skin;
        Player(String name, String skin) { this.name = name; this.skin = skin; }
        @Override public String getSkin() { return skin; }
        @Override public UUID getUniqueId() { return id; }
        @Override public String getName() { return name; }
        @Override public boolean hasPermission(String permission) { return true; }
        @Override public void chat(String message) {}
        @Override public boolean isOnline() { return true; }
        @Override public Object getPlayer() { return null; }
        @Override public void sendMessage(String message) {}
    }
}
