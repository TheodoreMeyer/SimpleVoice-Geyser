package io.github.theodoremeyer.simplevoicegeyser.velocity;

import io.github.theodoremeyer.simplevoicegeyser.common.auth.AuthRateLimiter;
import io.github.theodoremeyer.simplevoicegeyser.velocity.impl.data.ProxyPasswordStore;
import io.github.theodoremeyer.simplevoicegeyser.velocity.proxy.ProxyAuthServlet;
import io.github.theodoremeyer.simplevoicegeyser.velocity.proxy.ProxyJettyServer;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.servlet.ServletContextHandler;
import org.eclipse.jetty.servlet.ServletHolder;
import org.eclipse.jetty.websocket.server.config.JettyWebSocketServletContainerInitializer;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class ProxyAuthTest {
    @TempDir Path directory;

    private final HttpClient http = HttpClient.newHttpClient();
    private final UUID uuid = UUID.randomUUID();
    private VelocityPlugin plugin;
    private io.github.theodoremeyer.simplevoicegeyser.velocity.impl.data.VelocityConfigFile config;
    private Server server;
    private int port;

    @BeforeEach
    void setUp() throws Exception {
        plugin = new VelocityPlugin(null, LoggerFactory.getLogger("proxy-auth-test"), directory);
        ProxyPasswordStore store = new ProxyPasswordStore(directory.toFile(), LoggerFactory.getLogger("proxy-auth-test"), null);
        store.setPassword(uuid, "alice", "correct-horse");
        set("passwordStore", store);
        config = new io.github.theodoremeyer.simplevoicegeyser.velocity.impl.data.VelocityConfigFile(directory.toFile());
        set("configFile", config);
        set("authTokens", new io.github.theodoremeyer.simplevoicegeyser.common.auth.AuthTokens(
                new java.io.File(directory.toFile(), "auth-tokens.json"), () -> Duration.ofDays(7)));
        set("authRateLimiter", new AuthRateLimiter(3, Duration.ofMinutes(1), Duration.ofMinutes(1), message -> {}));

        server = new Server(new InetSocketAddress("127.0.0.1", 0));
        ServletContextHandler context = new ServletContextHandler();
        context.setContextPath("/");
        context.addServlet(new ServletHolder(new ProxyAuthServlet(plugin)), "/auth");
        server.setHandler(context);
        JettyWebSocketServletContainerInitializer.configure(context, (servlet, container) ->
                container.addMapping("/ws", (request, response) -> ProxyJettyServer.upgrade(plugin, request, response)));
        server.start();
        port = ((ServerConnector) server.getConnectors()[0]).getLocalPort();
    }

    @AfterEach
    void tearDown() throws Exception {
        server.stop();
    }

    @Test
    void goodPasswordGetsATicketAndBadLoginsAreIndistinguishableAndLockOut() throws Exception {
        JSONObject good = login("alice", "correct-horse");
        assertEquals(200, good.getInt("status"));
        assertFalse(good.getString("ticket").isBlank());

        JSONObject wrong = login("alice", "wrong-password");
        JSONObject unknown = login("nobody", "wrong-password");
        assertEquals(401, wrong.getInt("status"));
        assertEquals(wrong.getString("message"), unknown.getString("message"));

        for (int i = 0; i < 5; i++) login("alice", "wrong-password");
        assertTrue(login("alice", "correct-horse").getString("message").startsWith("Too many failed login attempts"));
    }

    @Test
    void upgradeNeedsAValidSingleUseTicket() throws Exception {
        assertEquals(403, upgradeStatus());
        assertEquals(403, upgradeStatus("svg", "garbage.ticket"));

        String ticket = login("alice", "correct-horse").getString("ticket");
        assertEquals(101, upgradeStatus("svg", ticket));
        assertEquals(403, upgradeStatus("svg", ticket));
    }

    @Test
    void aTicketSignedWithTheBackendSecretIsNotABrowserTicket() throws Exception {
        String backend = plugin.createProxyToken(uuid, "alice", "default", "Web", "0.2.0", "build");
        assertEquals(403, upgradeStatus("svg", backend));
    }

    @Test
    void tokenModeTradesACodeForASavedLoginWithoutAUsernameAndIgnoresPasswords() throws Exception {
        config.set("proxy.security.auth-type", "token");

        assertEquals(401, login("alice", "correct-horse").getInt("status"));

        String code = plugin.getAuthTokens().newCode(uuid, "alice");
        JSONObject first = post(new JSONObject().put("code", code));
        assertEquals(200, first.getInt("status"));
        String token = first.getString("token");
        assertEquals(401, post(new JSONObject().put("code", code)).getInt("status"));

        JSONObject again = post(new JSONObject().put("token", token));
        assertEquals(200, again.getInt("status"));
        assertFalse(again.has("token"));
        assertEquals(101, upgradeStatus("svg", again.getString("ticket")));

        assertEquals(1, plugin.getAuthTokens().revoke(uuid, 0));
        assertEquals(401, post(new JSONObject().put("token", token)).getInt("status"));
    }

    @Test
    void bothModeTakesEitherAPasswordOrALoginCode() throws Exception {
        config.set("proxy.security.auth-type", "both");

        assertEquals(200, login("alice", "correct-horse").getInt("status"));
        assertEquals(200, post(new JSONObject().put("code", plugin.getAuthTokens().newCode(uuid, "alice"))).getInt("status"));
        assertEquals(401, post(new JSONObject().put("username", "alice").put("password", "nope").put("code", "NOTACODE")).getInt("status"));
        assertEquals(200, post(new JSONObject().put("username", "alice").put("password", "correct-horse").put("code", "NOTACODE")).getInt("status"));
    }

    private JSONObject login(String username, String password) throws Exception {
        return post(new JSONObject().put("username", username).put("password", password));
    }

    private JSONObject post(JSONObject fields) throws Exception {
        JSONObject body = fields
                .put("clientType", new JSONObject().put("type", "Web").put("serverVersion", "0.2.0").put("serverBuild", "build"));
        HttpResponse<String> response = http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/auth"))
                        .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build(),
                HttpResponse.BodyHandlers.ofString());
        return new JSONObject(response.body()).put("status", response.statusCode());
    }

    private int upgradeStatus(String... subprotocols) throws Exception {
        WebSocket.Builder builder = http.newWebSocketBuilder();
        if (subprotocols.length > 0) {
            builder.subprotocols(subprotocols[0], java.util.Arrays.copyOfRange(subprotocols, 1, subprotocols.length));
        }
        try {
            WebSocket socket = builder.buildAsync(URI.create("ws://127.0.0.1:" + port + "/ws"), new WebSocket.Listener() {})
                    .get(5, TimeUnit.SECONDS);
            assertEquals(subprotocols.length == 0 ? "" : "svg", socket.getSubprotocol());
            socket.abort();
            return 101;
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof CompletionException wrapped) cause = wrapped.getCause();
            return ((WebSocketHandshakeException) cause).getResponse().statusCode();
        }
    }

    private void set(String name, Object value) throws Exception {
        Field field = VelocityPlugin.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(plugin, value);
    }
}
