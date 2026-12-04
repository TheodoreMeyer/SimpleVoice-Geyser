package io.github.theodoremeyer.simplevoicegeyser.core.server.packets;

import io.github.theodoremeyer.simplevoicegeyser.core.api.sender.SvgPlayer;
import io.github.theodoremeyer.simplevoicegeyser.core.server.connection.SvgConnection;
import io.github.theodoremeyer.simplevoicegeyser.core.server.connection.compatibility.ClientIdentity;
import io.github.theodoremeyer.simplevoicegeyser.core.server.servlets.JettyWebSocket;
import io.github.theodoremeyer.simplevoicegeyser.core.session.SessionNegotiation;
import org.eclipse.jetty.websocket.api.RemoteEndpoint;
import org.eclipse.jetty.websocket.api.Session;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CapabilitiesPacketTest {
    @Test
    void acknowledgesRequiredOpusSessionCapabilities() throws Exception {
        Fixture fixture = new Fixture();
        new CapabilitiesPacket().handle(fixture.socket, report(true));

        assertNotNull(fixture.socket.getSessionNegotiation());
        assertTrue(fixture.socket.getSessionNegotiation().supports("opus-mic"));
        assertTrue(fixture.socket.getSessionNegotiation().supports("opus-decode"));
        assertTrue(fixture.socket.getSessionNegotiation().supports("secure-context"));
        assertTrue(fixture.socket.getSessionNegotiation().supports("sender-uuid"));
        assertFalse(fixture.closed);
        assertEquals("capabilities_ack", new JSONObject(fixture.messages.getLast()).getString("type"));
    }

    @Test
    void closesSessionWhenRequiredCapabilityIsMissing() throws Exception {
        Fixture fixture = new Fixture();
        new CapabilitiesPacket().handle(fixture.socket, report(false));

        assertTrue(fixture.closed);
        assertEquals("required_capabilities_missing", fixture.closeReason);
        assertEquals("error", new JSONObject(fixture.messages.getFirst()).getString("type"));
    }

    @Test
    void rejectsMicFrameBeforeCapabilitiesAreReported() throws Exception {
        Fixture fixture = new Fixture();
        fixture.bindAuthenticatedConnection("0.2.0", "client-build");

        fixture.socket.onMessage(new byte[]{0x01}, 0, 1);
        assertTrue(fixture.closed);
        assertEquals("Opus microphone audio required", fixture.closeReason);
    }

    @Test
    void acceptsCapabilitiesAfterAuthentication() throws Exception {
        Fixture fixture = new Fixture();
        SvgConnection connection = fixture.bindAuthenticatedConnection("0.2.0", "client-build");

        new CapabilitiesPacket().handle(fixture.socket, report(true));

        assertNotNull(connection.getSessionNegotiation());
        assertEquals("client-build", connection.getSessionNegotiation().getGitHash());
        assertEquals("capabilities_ack", new JSONObject(fixture.messages.getLast()).getString("type"));
        assertFalse(fixture.closed);
    }

    @Test
    void rejectsCapabilitiesThatDoNotMatchJoinIdentity() throws Exception {
        Fixture fixture = new Fixture();
        fixture.bindAuthenticatedConnection("0.2.1", "client-build");

        new CapabilitiesPacket().handle(fixture.socket, report(true));

        assertTrue(fixture.closed);
        assertEquals("session_info_mismatch", fixture.closeReason);
        assertNull(fixture.socket.getSessionNegotiation());
    }

    @Test
    void rejectsCapabilitiesWithoutAudioObject() throws Exception {
        Fixture fixture = new Fixture();
        JSONObject sessionOnly = new JSONObject()
                .put("serverVersion", "0.2.0")
                .put("serverBuild", "client-build");

        new CapabilitiesPacket().handle(fixture.socket, sessionOnly);

        assertTrue(fixture.closed);
        assertEquals("invalid_capabilities", fixture.closeReason);
    }

    @Test
    void duplicateCapabilitiesReportReturnsAnErrorWithoutReplacingSessionData() throws Exception {
        Fixture fixture = new Fixture();
        new CapabilitiesPacket().handle(fixture.socket, report(true));
        SessionNegotiation firstReport = fixture.socket.getSessionNegotiation();

        new CapabilitiesPacket().handle(fixture.socket, report(false));

        assertSame(firstReport, fixture.socket.getSessionNegotiation());
        assertFalse(fixture.closed);
        assertTrue(new JSONObject(fixture.messages.getLast()).getString("message")
                .contains("already been reported"));
    }

    private static JSONObject report(boolean opusMic) {
        return new JSONObject()
                .put("serverVersion", "0.2.0")
                .put("serverBuild", "client-build")
                .put("audio", new JSONObject()
                        .put("opusMic", opusMic)
                        .put("supportsOpusDecoder", true)
                        .put("supportsSenderUuid", true)
                        .put("secureContext", true));
    }

    private static final class Fixture {
        private final List<String> messages = new ArrayList<>();
        private boolean closed;
        private String closeReason;
        private final JettyWebSocket socket = new JettyWebSocket();
        private Session session;

        private Fixture() throws Exception {
            RemoteEndpoint remote = proxy(RemoteEndpoint.class, (method, args) -> {
                if (method.equals("sendString")) messages.add((String) args[0]);
                return defaultValue(method, args);
            });
            session = proxy(Session.class, (method, args) -> switch (method) {
                case "isOpen" -> true;
                case "getRemote" -> remote;
                case "close" -> {
                    closed = true;
                    closeReason = args != null && args.length > 1 ? String.valueOf(args[1]) : "";
                    yield null;
                }
                default -> defaultValue(method, args);
            });
            Field field = JettyWebSocket.class.getDeclaredField("session");
            field.setAccessible(true);
            field.set(socket, session);
        }

        private SvgConnection bindAuthenticatedConnection(String version, String build) throws Exception {
            SvgPlayer player = new SvgPlayer() {
                @Override
                public java.util.UUID getUniqueId() {
                    return java.util.UUID.randomUUID();
                }

                @Override
                public boolean hasPermission(String permission) {
                    return true;
                }

                @Override
                public void chat(String message) {
                }

                @Override
                public boolean isOnline() {
                    return true;
                }

                @Override
                public Object getPlayer() {
                    return this;
                }

                @Override
                public void sendMessage(String message) {
                }

                @Override
                public String getName() {
                    return "test-player";
                }
            };
            var constructor = SvgConnection.class.getDeclaredConstructor(
                    Session.class, SvgPlayer.class, SessionNegotiation.class, ClientIdentity.class);
            constructor.setAccessible(true);
            SvgConnection connection = constructor.newInstance(
                    session, player, null, ClientIdentity.web(version, build));
            socket.setConnection(connection);
            var authenticated = SvgConnection.class.getDeclaredField("authenticated");
            authenticated.setAccessible(true);
            authenticated.setBoolean(connection, true);
            return connection;
        }

        @SuppressWarnings("unchecked")
        private static <T> T proxy(Class<T> type, Invocation invocation) {
            return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                    (instance, method, args) -> invocation.call(method.getName(), args));
        }

        private static Object defaultValue(String method, Object[] args) {
            return null;
        }
    }

    @FunctionalInterface
    private interface Invocation {
        Object call(String method, Object[] args);
    }
}
