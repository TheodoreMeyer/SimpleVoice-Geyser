package io.github.theodoremeyer.simplevoicegeyser.common.auth;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class LoginSubprotocolTest {
    @Test
    void readsTicketRegardlessOfOrder() {
        assertEquals("abc.def", LoginSubprotocol.ticketFrom(List.of("svg", "abc.def")));
        assertEquals("abc.def", LoginSubprotocol.ticketFrom(List.of("abc.def", "svg")));
    }

    @Test
    void rejectsMissingLabelOrTicket() {
        assertNull(LoginSubprotocol.ticketFrom(null));
        assertNull(LoginSubprotocol.ticketFrom(List.of()));
        assertNull(LoginSubprotocol.ticketFrom(List.of("svg")));
        assertNull(LoginSubprotocol.ticketFrom(List.of("abc.def")));
        assertNull(LoginSubprotocol.ticketFrom(Arrays.asList("svg", null, " ")));
    }
}
