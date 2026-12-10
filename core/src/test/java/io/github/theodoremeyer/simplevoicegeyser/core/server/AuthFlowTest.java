package io.github.theodoremeyer.simplevoicegeyser.core.server;

import io.github.theodoremeyer.simplevoicegeyser.common.auth.ProxyAuthToken;
import io.github.theodoremeyer.simplevoicegeyser.core.SvgCore;
import io.github.theodoremeyer.simplevoicegeyser.core.api.Platform;
import io.github.theodoremeyer.simplevoicegeyser.core.api.chat.SvgLogger;
import io.github.theodoremeyer.simplevoicegeyser.core.api.data.DataType;
import io.github.theodoremeyer.simplevoicegeyser.core.api.data.SvgConfig;
import io.github.theodoremeyer.simplevoicegeyser.core.api.data.SvgFile;
import io.github.theodoremeyer.simplevoicegeyser.core.api.sender.SvgPlayer;
import io.github.theodoremeyer.simplevoicegeyser.core.data.PlayerVcPswd;
import io.github.theodoremeyer.simplevoicegeyser.core.server.servlets.JettyWebSocket;
import io.github.theodoremeyer.simplevoicegeyser.core.svc.VoiceChatBridge;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class AuthFlowTest {
    private static final String SECRET = "proxy-secret";

    @TempDir
    Path directory;

    private final HttpClient http = HttpClient.newHttpClient();
    private final UUID uuid = UUID.randomUUID();
    private MemoryConfig config;
    private JettyServer server;
    private int port;

    @BeforeEach
    void setUp() throws Exception {
        config = new MemoryConfig();
        SvgCore core = new SvgCore(new TestPlatform(config, directory.toFile()));
        PlayerVcPswd passwords = new PlayerVcPswd(core);
        var field = SvgCore.class.getDeclaredField("playerVcPswd");
        field.setAccessible(true);
        field.set(core, passwords);
        passwords.setPassword(player("alice"), "correct-horse");
        passwords.setPassword(player("locky"), "correct-horse");

        try (ServerSocket free = new ServerSocket(0)) {
            port = free.getLocalPort();
        }
        server = new JettyServer("127.0.0.1", port);
        server.start();
    }

    @AfterEach
    void tearDown() throws Exception {
        server.stop();
        SvgCore.disable();
    }

    @Test
    void goodPasswordGetsATicketAndBadLoginsAreIndistinguishable() throws Exception {
        JSONObject good = login("alice", "correct-horse");
        assertEquals(200, good.getInt("status"));
        assertFalse(good.getString("ticket").isBlank());

        JSONObject wrong = login("alice", "wrong-password");
        JSONObject unknown = login("nobody", "wrong-password");
        assertEquals(401, wrong.getInt("status"));
        assertEquals(401, unknown.getInt("status"));
        assertEquals(wrong.getString("message"), unknown.getString("message"));
        assertFalse(wrong.has("ticket"));
    }

    @Test
    void repeatedFailuresLockTheAccountEvenForTheRightPassword() throws Exception {
        for (int i = 0; i < 10; i++) {
            login("locky", "wrong-password");
        }
        JSONObject locked = login("locky", "correct-horse");
        assertEquals(401, locked.getInt("status"));
        assertTrue(locked.getString("message").startsWith("Too many failed login attempts"));
    }

    @Test
    void upgradeNeedsAValidSingleUseTicketAndEchoesOnlyTheLabel() throws Exception {
        assertEquals(403, upgradeStatus(List.of()));
        assertEquals(403, upgradeStatus(List.of("svg")));
        assertEquals(403, upgradeStatus(List.of("svg", "garbage.ticket")));

        String ticket = login("alice", "correct-horse").getString("ticket");
        Received received = open(ticket);
        assertEquals("svg", received.socket.getSubprotocol());
        assertEquals(4008, received.closeCode.get(5, TimeUnit.SECONDS));
        assertTrue(received.text.get(5, TimeUnit.SECONDS).contains("incompatible server release"));
        assertFalse(received.text.get().contains(ticket));

        assertEquals(403, upgradeStatus(List.of("svg", ticket)));
    }

    @Test
    void tokenModeTradesACodeForASavedLoginWithoutAUsernameAndIgnoresPasswords() throws Exception {
        config.set("server.security.auth-type", "token");
        var tokens = JettyWebSocket.AUTHENTICATOR.tokens();

        assertEquals(401, login("alice", "correct-horse").getInt("status"));

        String code = tokens.newCode(uuid, "alice");
        JSONObject first = post(new JSONObject().put("code", code));
        assertEquals(200, first.getInt("status"));
        assertFalse(first.getString("ticket").isBlank());
        String token = first.getString("token");
        assertEquals(401, post(new JSONObject().put("code", code)).getInt("status"));

        JSONObject again = post(new JSONObject().put("token", token));
        assertEquals(200, again.getInt("status"));
        assertFalse(again.has("token"));
        assertEquals("svg", open(again.getString("ticket")).socket.getSubprotocol());
        assertEquals(401, post(new JSONObject().put("token", token + "x")).getInt("status"));

        assertEquals(1, tokens.revoke(uuid, 0));
        assertEquals(401, post(new JSONObject().put("token", token)).getInt("status"));
    }

    @Test
    void bothModeTakesEitherAPasswordOrALoginCode() throws Exception {
        config.set("server.security.auth-type", "both");
        var tokens = JettyWebSocket.AUTHENTICATOR.tokens();

        assertEquals(200, login("alice", "correct-horse").getInt("status"));
        assertEquals(200, post(new JSONObject().put("code", tokens.newCode(uuid, "alice"))).getInt("status"));
        assertEquals(401, post(new JSONObject().put("username", "alice").put("password", "nope").put("code", "NOTACODE")).getInt("status"));
        assertEquals(200, post(new JSONObject().put("username", "alice").put("password", "correct-horse").put("code", "NOTACODE")).getInt("status"));
    }

    @Test
    void passwordModeIgnoresLoginCodes() throws Exception {
        String code = JettyWebSocket.AUTHENTICATOR.tokens().newCode(uuid, "alice");
        assertEquals(401, post(new JSONObject().put("code", code)).getInt("status"));
    }

    @Test
    void proxyTicketsAreHonouredOnlyInProxyMode() throws Exception {
        String ticket = ProxyAuthToken.create(uuid, "alice", SECRET, Duration.ofSeconds(60), "Web", "0.0.1", "build");
        assertEquals(403, upgradeStatus(List.of("svg", ticket)));

        config.set("proxy.enabled", true);
        config.set("proxy.shared-secret", SECRET);
        assertEquals("svg", open(ticket).socket.getSubprotocol());
    }

    private JSONObject login(String username, String password) throws Exception {
        return post(new JSONObject().put("username", username).put("password", password));
    }

    private JSONObject post(JSONObject fields) throws Exception {
        JSONObject body = fields
                .put("clientType", new JSONObject().put("type", "Web").put("serverVersion", "0.0.1").put("serverBuild", "build"));
        HttpResponse<String> response = http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/auth"))
                        .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build(),
                HttpResponse.BodyHandlers.ofString());
        return new JSONObject(response.body()).put("status", response.statusCode());
    }

    private int upgradeStatus(List<String> subprotocols) throws Exception {
        WebSocket.Builder builder = http.newWebSocketBuilder();
        if (!subprotocols.isEmpty()) {
            builder.subprotocols(subprotocols.get(0), subprotocols.subList(1, subprotocols.size()).toArray(String[]::new));
        }
        try {
            builder.buildAsync(URI.create("ws://127.0.0.1:" + port + "/ws"), new WebSocket.Listener() {})
                    .get(5, TimeUnit.SECONDS).abort();
            return 101;
        } catch (Exception e) {
            Throwable cause = e instanceof java.util.concurrent.ExecutionException ? e.getCause() : e;
            if (cause instanceof CompletionException wrapped) cause = wrapped.getCause();
            return ((WebSocketHandshakeException) cause).getResponse().statusCode();
        }
    }

    private Received open(String ticket) throws Exception {
        Received received = new Received();
        received.socket = http.newWebSocketBuilder().subprotocols("svg", ticket)
                .buildAsync(URI.create("ws://127.0.0.1:" + port + "/ws"), received.listener())
                .get(5, TimeUnit.SECONDS);
        return received;
    }

    private static final class Received {
        final CompletableFuture<String> text = new CompletableFuture<>();
        final CompletableFuture<Integer> closeCode = new CompletableFuture<>();
        WebSocket socket;

        WebSocket.Listener listener() {
            return new WebSocket.Listener() {
                @Override
                public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                    text.complete(data.toString());
                    webSocket.request(1);
                    return null;
                }

                @Override
                public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
                    closeCode.complete(statusCode);
                    return null;
                }
            };
        }
    }

    private SvgPlayer player(String name) {
        return new SvgPlayer() {
            @Override public UUID getUniqueId() { return name.equals("alice") ? uuid : UUID.nameUUIDFromBytes(name.getBytes()); }
            @Override public boolean hasPermission(String permission) { return true; }
            @Override public void chat(String message) {}
            @Override public boolean isOnline() { return true; }
            @Override public Object getPlayer() { return this; }
            @Override public void sendMessage(String message) {}
            @Override public String getName() { return name; }
        };
    }

    private static final class TestPlatform implements Platform {
        private final MemoryConfig config;
        private final File dataFolder;

        private TestPlatform(MemoryConfig config, File dataFolder) {
            this.config = config;
            this.dataFolder = dataFolder;
        }

        @Override public void platformDisable() {}
        @Override public String getPrefix() { return ""; }
        @Override public String getServerMcVersion() { return "test"; }
        @Override public String getServerPlatform() { return "test"; }
        @Override public VoiceChatBridge registerVcBridge() { return null; }
        @Override public SvgLogger getSvgLogger() { return new NoopLogger(); }
        @Override public SvgFile getFile(DataType type) { return config; }
        @Override public File getDataFolder() { return dataFolder; }
        @Override public boolean isDependencyEnabled(String name) { return false; }
    }

    private static final class MemoryConfig extends SvgFile {
        private final Map<String, Object> values = new java.util.concurrent.ConcurrentHashMap<>(SvgConfig.codeDefaults());

        @Override public Set<String> getKeys() { return values.keySet(); }
        @Override public boolean has(String key) { return values.containsKey(key); }
        @Override public void set(String path, Object value) { values.put(path, value); }
        @Override public String getString(String path) { return getString(path, null); }
        @Override public String getString(String path, String def) {
            Object value = values.get(path);
            return value == null ? def : String.valueOf(value);
        }
        @Override public boolean getBoolean(String path, boolean def) {
            Object value = values.get(path);
            return value instanceof Boolean bool ? bool : def;
        }
        @Override public int getInt(String path, int def) {
            Object value = values.get(path);
            return value instanceof Number number ? number.intValue() : def;
        }
        @Override public double getDouble(String path, double def) {
            Object value = values.get(path);
            return value instanceof Number number ? number.doubleValue() : def;
        }
        @Override public List<String> getStringList(String path, List<String> def) {
            Object value = values.get(path);
            if (value instanceof List<?> list) {
                return list.stream().map(String::valueOf).toList();
            }
            return def;
        }
        @Override public void save() {}
        @Override public void reload() {}
        @Override public File getFile() { return null; }
        @Override public String backup() { return null; }
    }

    private static final class NoopLogger implements SvgLogger {
        @Override public void info(String msg) {}
        @Override public void warning(String msg) {}
        @Override public void error(String msg) {}
        @Override public void severe(String msg) {}
        @Override public void error(String msg, Throwable throwable) {}
    }
}
