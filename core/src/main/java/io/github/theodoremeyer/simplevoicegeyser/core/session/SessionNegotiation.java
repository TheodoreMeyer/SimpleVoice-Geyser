package io.github.theodoremeyer.simplevoicegeyser.core.session;

import java.util.Set;

/** Immutable information reported by a client for its session. */
public final class SessionNegotiation {
    private final String serverVersion;
    private final String gitHash;
    private final Set<String> capabilities;

    /**
     * Stores the client target release, target build identifier, and reported capabilities.
     *
     * @param serverVersion release version the client targets
     * @param gitHash build identifier the client targets
     * @param capabilities feature capabilities reported by the client
     */
    public SessionNegotiation(String serverVersion, String gitHash, Set<String> capabilities) {
        this.serverVersion = serverVersion == null ? "" : serverVersion;
        this.gitHash = gitHash == null ? "" : gitHash;
        this.capabilities = Set.copyOf(capabilities);
    }

    /** @return server release version the client targets */
    public String getServerVersion() { return serverVersion; }
    /** @return Git/build identifier the client targets */
    public String getGitHash() { return gitHash; }
    /** @return immutable set of reported feature capabilities */
    public Set<String> getCapabilities() { return capabilities; }
    /** @return whether the client reported {@code capability} */
    public boolean supports(String capability) { return capabilities.contains(capability); }
    /** @return whether every required capability was reported */
    public boolean supportsAll(Set<String> required) { return capabilities.containsAll(required); }
}
