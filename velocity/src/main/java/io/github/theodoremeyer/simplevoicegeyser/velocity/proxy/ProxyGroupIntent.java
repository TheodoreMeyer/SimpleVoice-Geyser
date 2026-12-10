package io.github.theodoremeyer.simplevoicegeyser.velocity.proxy;

/**
 * Ephemeral proxy-side memory of the group a browser session wants after a
 * Velocity server switch. No shared database — lives only while the WebSocket
 * session is authenticated.
 */
public final class ProxyGroupIntent {

    private final String name;
    private final String password;
    private final String groupType;
    private final boolean preferCreate;

    /**
     * @param name         SVC group name
     * @param password     group password (may be empty)
     * @param groupType    isolated | normal | open (create only; may be blank on join)
     * @param preferCreate {@code true} when this browser created the group (recreate on new backend)
     */
    public ProxyGroupIntent(String name, String password, String groupType, boolean preferCreate) {
        this.name = name == null ? "" : name.trim();
        this.password = password == null ? "" : password;
        this.groupType = groupType == null ? "" : groupType.trim().toLowerCase();
        this.preferCreate = preferCreate;
    }

    public String name() {
        return name;
    }

    public String password() {
        return password;
    }

    public String groupType() {
        return groupType.isEmpty() ? "isolated" : groupType;
    }

    public boolean preferCreate() {
        return preferCreate;
    }

    public boolean isValid() {
        return !name.isEmpty();
    }
}
