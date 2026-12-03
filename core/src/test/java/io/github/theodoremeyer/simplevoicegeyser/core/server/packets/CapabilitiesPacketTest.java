package io.github.theodoremeyer.simplevoicegeyser.core.server.packets;

import io.github.theodoremeyer.simplevoicegeyser.core.server.servlets.JettyWebSocket;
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

        private Fixture() throws Exception {
            RemoteEndpoint remote = proxy(RemoteEndpoint.class, (method, args) -> {
                if (method.equals("sendString")) messages.add((String) args[0]);
                return defaultValue(method, args);
            });
            Session session = proxy(Session.class, (method, args) -> switch (method) {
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
