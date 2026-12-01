package io.github.theodoremeyer.simplevoicegeyser.common.auth;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Rolling auth rate limiter for browser login endpoints (core and Velocity proxy).
 */
public final class AuthRateLimiter {

    private final int maxFailures;
    private final long windowMillis;
    private final long lockMillis;
    private final Consumer<String> lockWarn;

    private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();

    /**
     * Creates the limiter.
     *
     * @param maxFailures  max allowed failures in window
     * @param window       window duration
     * @param lockDuration lock duration on exceeding max failures
     * @param lockWarn     optional callback when an account is temporarily locked; receives the warning message
     */
    public AuthRateLimiter(
            int maxFailures,
            Duration window,
            Duration lockDuration,
            Consumer<String> lockWarn
    ) {
        this.maxFailures = maxFailures;
        this.windowMillis = window.toMillis();
        this.lockMillis = lockDuration.toMillis();
        this.lockWarn = lockWarn;
    }

    /**
     * Gets whether login is currently allowed for the username.
     *
     * @param username normalized username
     * @return true if allowed
     */
    public boolean allow(String username) {
        long now = System.currentTimeMillis();
        cleanup(now);

        Entry entry = entries.computeIfAbsent(username, ignored -> new Entry(now));
        synchronized (entry) {
            entry.lastSeen = now;

            if (now < entry.lockUntil) {
                return false;
            }

            if (now - entry.windowStart > windowMillis) {
                entry.windowStart = now;
                entry.failures = 0;
                entry.lockUntil = 0;
            }

            return true;
        }
    }

    /**
     * Records a failed authentication attempt.
     *
     * @param username normalized username
     */
    public void recordFailure(String username) {
        long now = System.currentTimeMillis();
        cleanup(now);

        Entry entry = entries.computeIfAbsent(username, ignored -> new Entry(now));
        synchronized (entry) {
            entry.lastSeen = now;

            if (now - entry.windowStart > windowMillis) {
                entry.windowStart = now;
                entry.failures = 0;
                entry.lockUntil = 0;
            }

            entry.failures++;

            if (entry.failures >= maxFailures) {
                entry.lockUntil = now + lockMillis;
                entry.failures = 0;
                entry.windowStart = now;

                if (lockWarn != null) {
                    lockWarn.accept(
                            "[Authenticator] Account temporarily locked due to failed auth: " + username
                    );
                }
            }
        }
    }

    /**
     * Clears failure records for a username upon successful auth.
     *
     * @param username normalized username
     */
    public void reset(String username) {
        entries.remove(username);
    }

    private void cleanup(long now) {
        long maxAge = windowMillis + lockMillis;
        entries.entrySet().removeIf(entry ->
                now - entry.getValue().lastSeen > maxAge &&
                        now >= entry.getValue().lockUntil
        );
    }

    private static final class Entry {
        private long windowStart;
        private int failures = 0;
        private volatile long lockUntil = 0;
        private volatile long lastSeen;

        private Entry(long now) {
            this.lastSeen = now;
            this.windowStart = now;
        }
    }
}