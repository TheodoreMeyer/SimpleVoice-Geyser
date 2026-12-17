package io.github.theodoremeyer.simplevoicegeyser.common.auth;

import java.util.List;

public final class LoginSubprotocol {

    // A browser fails the handshake unless the server echoes an offered subprotocol; echo only this, never the ticket.
    public static final String LABEL = "svg";

    private LoginSubprotocol() {}

    public static String ticketFrom(List<String> offered) {
        if (offered == null || !offered.contains(LABEL)) {
            return null;
        }
        for (String value : offered) {
            if (value != null && !value.isBlank() && !LABEL.equals(value)) {
                return value;
            }
        }
        return null;
    }
}
