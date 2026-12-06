package io.github.theodoremeyer.simplevoicegeyser.common.auth;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

public final class AuthTokens {

    private static final Duration CODE_TTL = Duration.ofMinutes(5);
    private static final int MAX_CODE_GUESSES = 5;
    private static final SecureRandom RANDOM = new SecureRandom();

    public record Session(UUID uuid, String username, long createdAt, long lastUsedAt, long expiresAt) {}

    // Only a digest of the token is kept so a copy of the file cannot log anyone in.
    private record Stored(Session session, String digest) {}

    private static final class Code {
        private final UUID uuid;
        private final String username;
        private final String value;
        private final long expiresAt;
        private int guesses;

        private Code(UUID uuid, String username, String value, long expiresAt) {
            this.uuid = uuid;
            this.username = username;
            this.value = value;
            this.expiresAt = expiresAt;
        }
    }

    private final File file;
    private final Supplier<Duration> lifetime;
    private final LongSupplier clock;
    private final ConcurrentHashMap<String, Code> codes = new ConcurrentHashMap<>();
    private final List<Stored> sessions = new ArrayList<>();

    public AuthTokens(File file, Supplier<Duration> lifetime) {
        this(file, lifetime, System::currentTimeMillis);
    }

    AuthTokens(File file, Supplier<Duration> lifetime, LongSupplier clock) {
        this.file = file;
        this.lifetime = lifetime;
        this.clock = clock;
        load();
    }

    public String newCode(UUID uuid, String username) {
        String value = String.format("%06d", RANDOM.nextInt(1_000_000));
        codes.put(key(username), new Code(uuid, username, value, clock.getAsLong() + CODE_TTL.toMillis()));
        return value;
    }

    public synchronized Issued redeemCode(String username, String code) {
        Code pending = codes.get(key(username));
        if (pending == null) {
            return null;
        }
        if (clock.getAsLong() >= pending.expiresAt) {
            codes.remove(key(username), pending);
            return null;
        }
        if (code == null || !MessageDigest.isEqual(
                pending.value.getBytes(StandardCharsets.UTF_8), code.getBytes(StandardCharsets.UTF_8))) {
            if (++pending.guesses >= MAX_CODE_GUESSES) {
                codes.remove(key(username), pending);
            }
            return null;
        }
        codes.remove(key(username), pending);

        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        long now = clock.getAsLong();
        sessions.add(new Stored(
                new Session(pending.uuid, pending.username, now, now, now + lifetime.get().toMillis()),
                digest(token)));
        save();
        return new Issued(token, pending.uuid, pending.username);
    }

    public record Issued(String token, UUID uuid, String username) {}

    public synchronized Session validate(String username, String token) {
        if (token == null || token.isEmpty()) {
            return null;
        }
        byte[] wanted = digest(token).getBytes(StandardCharsets.UTF_8);
        long now = clock.getAsLong();
        boolean purged = purgeExpired(now);
        for (int i = 0; i < sessions.size(); i++) {
            Stored stored = sessions.get(i);
            if (MessageDigest.isEqual(wanted, stored.digest.getBytes(StandardCharsets.UTF_8))
                    && stored.session.username.equalsIgnoreCase(username == null ? "" : username.trim())) {
                Session s = stored.session;
                Session used = new Session(s.uuid, s.username, s.createdAt, now, s.expiresAt);
                sessions.set(i, new Stored(used, stored.digest));
                save();
                return used;
            }
        }
        if (purged) {
            save();
        }
        return null;
    }

    public synchronized List<Session> list(UUID uuid) {
        if (purgeExpired(clock.getAsLong())) {
            save();
        }
        List<Session> out = new ArrayList<>();
        for (Stored stored : sessions) {
            if (stored.session.uuid.equals(uuid)) {
                out.add(stored.session);
            }
        }
        return out;
    }

    public synchronized int revoke(UUID uuid, int number) {
        int removed = 0;
        int position = 0;
        for (int i = 0; i < sessions.size(); ) {
            if (!sessions.get(i).session.uuid.equals(uuid)) {
                i++;
                continue;
            }
            position++;
            if (number == 0 || number == position) {
                sessions.remove(i);
                removed++;
            } else {
                i++;
            }
        }
        if (removed > 0) {
            save();
        }
        return removed;
    }

    public static String describe(int number, Session session) {
        DateTimeFormatter format = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);
        return number + ". created " + format.format(Instant.ofEpochMilli(session.createdAt()))
                + ", last used " + format.format(Instant.ofEpochMilli(session.lastUsedAt()))
                + ", expires " + format.format(Instant.ofEpochMilli(session.expiresAt()));
    }

    public static String codeMessage(String code, String username) {
        return "Login code: " + code + " (valid 5 minutes, one use). On the web page enter the username "
                + username + " and this code.";
    }

    private boolean purgeExpired(long now) {
        return sessions.removeIf(s -> now >= s.session.expiresAt);
    }

    private static String key(String username) {
        return username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
    }

    private static String digest(String token) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private void load() {
        if (!file.isFile()) {
            return;
        }
        try {
            JSONArray array = new JSONObject(Files.readString(file.toPath(), StandardCharsets.UTF_8))
                    .optJSONArray("sessions");
            if (array == null) {
                return;
            }
            for (int i = 0; i < array.length(); i++) {
                JSONObject o = array.getJSONObject(i);
                sessions.add(new Stored(new Session(
                        UUID.fromString(o.getString("uuid")),
                        o.getString("username"),
                        o.getLong("created"),
                        o.getLong("lastUsed"),
                        o.getLong("expires")), o.getString("digest")));
            }
        } catch (Exception e) {
            // A damaged file must not stop the server; affected players run the command again.
            sessions.clear();
        }
    }

    private void save() {
        JSONArray array = new JSONArray();
        for (Stored stored : sessions) {
            Session s = stored.session;
            array.put(new JSONObject()
                    .put("uuid", s.uuid.toString())
                    .put("username", s.username)
                    .put("created", s.createdAt)
                    .put("lastUsed", s.lastUsedAt)
                    .put("expires", s.expiresAt)
                    .put("digest", stored.digest));
        }
        try {
            File parent = file.getAbsoluteFile().getParentFile();
            if (parent != null) {
                parent.mkdirs();
            }
            File tmp = new File(file.getPath() + ".tmp");
            Files.writeString(tmp.toPath(), new JSONObject().put("sessions", array).toString(2), StandardCharsets.UTF_8);
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new IllegalStateException("Could not save " + file, e);
        }
    }
}
