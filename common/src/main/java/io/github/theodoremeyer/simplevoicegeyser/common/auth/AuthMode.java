package io.github.theodoremeyer.simplevoicegeyser.common.auth;

import java.util.Locale;

public enum AuthMode {
    PASSWORD, TOKEN, BOTH;

    public static AuthMode of(String configValue) {
        if (configValue != null) {
            for (AuthMode mode : values()) {
                if (mode.name().equalsIgnoreCase(configValue.trim())) {
                    return mode;
                }
            }
        }
        return PASSWORD;
    }

    public boolean password() {
        return this != TOKEN;
    }

    public boolean token() {
        return this != PASSWORD;
    }

    public String wire() {
        return name().toLowerCase(Locale.ROOT);
    }
}
