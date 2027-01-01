package io.github.theodoremeyer.simplevoicegeyser.core.audio;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MicAudioFormatTest {
    @Test void acceptsOnlyValidRawOpusPacketLengths() {
        assertEquals(1, MicAudioFormat.values().length);
        assertEquals("opus", MicAudioFormat.OPUS.protocolName());
        assertTrue(MicAudioFormat.OPUS.acceptsPacketLength(1));
        assertTrue(MicAudioFormat.OPUS.acceptsPacketLength(1275));
        assertFalse(MicAudioFormat.OPUS.acceptsPacketLength(0));
        assertFalse(MicAudioFormat.OPUS.acceptsPacketLength(1276));
    }
}
