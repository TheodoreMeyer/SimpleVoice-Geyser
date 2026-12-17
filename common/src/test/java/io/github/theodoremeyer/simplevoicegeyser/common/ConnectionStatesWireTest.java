package io.github.theodoremeyer.simplevoicegeyser.common;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ConnectionStatesWireTest {

    @Test
    void errorMessageTypeUsesLowercaseWireString() {
        assertEquals("error", ConnectionStates.MessageType.ERROR.getJsonString());
    }

    @Test
    void timeoutDisconnectCodeIs4002() {
        assertEquals(4002, ConnectionStates.DisconnectCodes.TIMEOUT.getCode());
    }
}