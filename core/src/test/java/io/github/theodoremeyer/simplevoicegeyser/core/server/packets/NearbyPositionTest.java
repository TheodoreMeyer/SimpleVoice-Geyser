package io.github.theodoremeyer.simplevoicegeyser.core.server.packets;

import io.github.theodoremeyer.simplevoicegeyser.core.api.sender.SvgPlayer.PositionSnapshot;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NearbyPositionTest {
    @Test
    void sameWorldAndThreeDimensionalDistanceDetermineProximity() {
        var home = new PositionSnapshot("world", 0, 0, 0);
        assertTrue(VoicePlayersBroadcaster.inRange(home, new PositionSnapshot("world", 3, 4, 0), 5));
        assertFalse(VoicePlayersBroadcaster.inRange(home, new PositionSnapshot("world", 3, 4.1, 0), 5));
        assertFalse(VoicePlayersBroadcaster.inRange(home, new PositionSnapshot("other", 0, 0, 0), 5));
        assertNull(VoicePlayersBroadcaster.inRange(home, null, 5));
        assertNull(VoicePlayersBroadcaster.inRange(home, home, Double.NaN));
    }
}
