package io.github.theodoremeyer.simplevoicegeyser.velocity.proxy;

import io.github.theodoremeyer.simplevoicegeyser.common.auth.LoginSubprotocol;
import org.eclipse.jetty.websocket.api.Session;
import org.slf4j.Logger;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Bridges a browser WebSocket session to the WebSocket of a SimpleVoice-Geyser
 * backend server, forwarding text and binary frames in both directions.
 * <p>
 * Stale connections (e.g. after {@link #reconnect(String)}) are detected via
 * monotonically increasing connection ids and closed instead of forwarded.
 */
public final class BackendRelay {
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final int MAX_MESSAGE_SIZE = 1024 * 1024;
    private final Session clientSession;
    private final Logger logger;
    private final Consumer<String> onBackendText;
    private static final HttpClient HTTP_CLIENT = HttpClient.newHttpClient();
    private final AtomicLong connectionIdCounter = new AtomicLong();
    private volatile WebSocket backendSocket;
    private volatile long currentConnectionId;
    private volatile String ticket;
    private volatile String capabilitiesPayload;

    /** One chain for every outbound frame: java.net.http permits only one pending send. */
    private CompletableFuture<?> sendChain = CompletableFuture.completedFuture(null);
    private int pendingBinaryFrames;
    private static final int MAX_PENDING_BINARY_FRAMES = 4;

    /**
     * Create a relay for the given browser session.
     *
     * @param clientSession the browser WebSocket session to serve
     * @param logger        logger used for diagnostics
     */
    public BackendRelay(Session clientSession, Logger logger) {
        this(clientSession, logger, null);
    }

    /**
     * Create a relay for the given browser session with a backend text hook.
     *
     * @param clientSession the browser WebSocket session to serve
     * @param logger        logger used for diagnostics
     * @param onBackendText optional callback for complete backend text frames (before/alongside client forward)
     */
    public BackendRelay(Session clientSession, Logger logger, Consumer<String> onBackendText) {
        this.clientSession = clientSession;
        this.logger = logger;
        this.onBackendText = onBackendText;
    }

    /**
     * Open a WebSocket connection to a backend, presenting the login ticket in the subprotocol list.
     * Any previous connection is invalidated; its socket is closed if it completes later.
     *
     * @param backendUrl WebSocket URL of the backend to connect to
     * @param ticket     single-use login ticket for this connection
     */
    public void connect(String backendUrl, String ticket) {
        long id;
        synchronized (this) {
            this.ticket = ticket;
            id = connectionIdCounter.incrementAndGet();
            currentConnectionId = id;
        }
        HTTP_CLIENT.newWebSocketBuilder()
                    .connectTimeout(CONNECT_TIMEOUT)
                    .subprotocols(LoginSubprotocol.LABEL, ticket)
                    .buildAsync(URI.create(backendUrl), new Listener(id))
                    .whenComplete((socket, error) -> {
                        synchronized (BackendRelay.this) {
                            if (currentConnectionId != id) {
                                if (socket != null) socket.sendClose(1000, "stale_connection");
                                return;
                            }
                            if (error != null) {
                                logger.error(
                                        "[Proxy] Backend relay connect failed to {} — closing browser: {}",
                                        backendUrl,
                                        error.toString()
                                );
                                closeBackend(1011, "backend_connect_failed");
                                closeClient(1011, "backend_connect_failed");
                                return;
                            }
                            WebSocket previousSocket = backendSocket;
                            backendSocket = socket;
                            if (previousSocket != null) {
                                try {
                                    previousSocket.sendClose(1000, "backend_switch");
                                } catch (Exception e) {
                                    logger.debug("Failed to close previous backend websocket cleanly", e);
                                }
                            }
                            if (capabilitiesPayload != null && !capabilitiesPayload.isBlank()) sendText(socket, capabilitiesPayload, id);
                        }
                    });
    }

    /**
     * Switch to a different backend without closing the browser session.
     * Presents the current ticket and re-sends the stored capabilities payload on the new connection.
     *
     * @param newBackendUrl WebSocket URL of the backend to switch to
     */
    public synchronized void reconnect(String newBackendUrl) {
        connect(newBackendUrl, ticket);
    }

    /**
     * Forward a text frame from the browser to the backend, if connected.
     *
     * @param text raw text frame to relay
     */
    public synchronized void forwardText(String text) {
        WebSocket socket = backendSocket;
        if (socket != null) {
            sendText(socket, text, currentConnectionId);
        }
    }

    /**
     * Forward a binary frame from the browser to the backend, if connected.
     *
     * @param bytes  source buffer
     * @param offset start offset of the frame within {@code bytes}
     * @param length number of bytes in the frame
     */
    public synchronized void forwardBinary(byte[] bytes, int offset, int length) {
        WebSocket socket = backendSocket;
        if (socket == null || pendingBinaryFrames >= MAX_PENDING_BINARY_FRAMES) {
            return;
        }

        byte[] copy = java.util.Arrays.copyOfRange(bytes, offset, offset + length);
        pendingBinaryFrames++;
        sendBinary(socket, ByteBuffer.wrap(copy), currentConnectionId);
    }

    /**
     * Close both the backend socket and the browser session.
     *
     * @param code   WebSocket close code
     * @param reason human-readable close reason
     */
    public synchronized void close(int code, String reason) {
        // Invalidate any in-flight connect() so a late handshake cannot
        // assign backendSocket / send join after the browser session is gone.
        currentConnectionId = connectionIdCounter.incrementAndGet();
        ticket = null;
        capabilitiesPayload = null;
        closeBackend(code, reason);
        closeClient(code, reason);
    }

    /**
     * Replace the ticket presented when (re)connecting to a backend.
     *
     * @param newTicket fresh single-use ticket
     */
    public void updateTicket(String newTicket) { ticket = newTicket; }

    /**
     * Replace the capabilities payload sent right after the backend connection opens.
     *
     * @param payload new JSON capabilities payload, or {@code null} to clear it
     */
    public void updateCapabilitiesPayload(String payload) { capabilitiesPayload = payload; }

    private void closeBackend(int code, String reason) {
        WebSocket socket = backendSocket;
        backendSocket = null;
        if (socket != null) {
            try {
                socket.sendClose(code, reason);
            } catch (Exception e) {
                logger.debug("Failed to close backend websocket cleanly", e);
            }
        }
    }
    private synchronized void sendText(WebSocket socket, String text, long connectionId) {
        enqueueSend(socket, connectionId, () -> socket.sendText(text, true), "text", false);
    }
    private synchronized void sendBinary(WebSocket socket, ByteBuffer data, long connectionId) {
        enqueueSend(socket, connectionId, () -> socket.sendBinary(data, true), "binary", true);
    }

    private void enqueueSend(WebSocket socket, long connectionId,
                             java.util.function.Supplier<CompletableFuture<WebSocket>> send,
                             String frameType, boolean binary) {
        sendChain = sendChain.handle((ignored, error) -> null)
                .thenCompose(ignored -> isCurrent(socket, connectionId)
                        ? send.get() : CompletableFuture.completedFuture(null))
                .whenComplete((ignored, error) -> {
                    if (binary) {
                        synchronized (BackendRelay.this) {
                            pendingBinaryFrames = Math.max(0, pendingBinaryFrames - 1);
                        }
                    }
                    if (error != null && isCurrent(socket, connectionId)) {
                        logger.warn(
                                "[Proxy] Backend {} send failed — closing browser reconnectably: {}",
                                frameType,
                                error.toString()
                        );
                        // Invalidate the relay so queued frames are skipped after a real send failure.
                        close(1011, "backend_send_failed");
                    }
                });
    }

    private synchronized boolean isCurrent(WebSocket socket, long connectionId) {
        return connectionId == currentConnectionId && backendSocket == socket;
    }
    private void closeClient(int code, String reason) {
        if (!clientSession.isOpen()) return;
        try { clientSession.close(code, reason); } catch (Exception e) { logger.debug("Failed to close client websocket cleanly", e); }
    }

    private final class Listener implements WebSocket.Listener {
        private final StringBuilder textBuffer = new StringBuilder();
        private ByteBuffer binaryBuffer;
        private int textSize;
        private int binarySize;
        private final long connectionId;
        Listener(long connectionId) { this.connectionId = connectionId; }
        @Override public void onOpen(WebSocket socket) { socket.request(1); }
        @Override public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
            if (textSize > MAX_MESSAGE_SIZE - data.length()) {
                textBuffer.setLength(0); textSize = 0;
                closeClient(1009, "backend_message_too_large");
                socket.sendClose(1009, "message_too_large");
                return CompletableFuture.completedFuture(null);
            }
            textBuffer.append(data);
            textSize += data.length();
            if (last) {
                String text = textBuffer.toString(); textBuffer.setLength(0); textSize = 0;
                if (connectionId == currentConnectionId) {
                    if (onBackendText != null) {
                        try {
                            onBackendText.accept(text);
                        } catch (Exception e) {
                            logger.debug("Backend text hook failed", e);
                        }
                    }
                    try {
                        clientSession.getRemote().sendString(text);
                    } catch (Exception e) {
                        logger.debug("Failed to forward backend text frame", e);
                    }
                }
            }
            socket.request(1); return CompletableFuture.completedFuture(null);
        }
        @Override public CompletionStage<?> onBinary(WebSocket socket, ByteBuffer data, boolean last) {
            if (connectionId != currentConnectionId) { socket.request(1); return CompletableFuture.completedFuture(null); }
            int frameSize = data.remaining();
            if (binarySize > MAX_MESSAGE_SIZE - frameSize) {
                binaryBuffer = null; binarySize = 0;
                closeClient(1009, "backend_message_too_large");
                socket.sendClose(1009, "message_too_large");
                return CompletableFuture.completedFuture(null);
            }
            if (binaryBuffer == null) binaryBuffer = ByteBuffer.allocate(Math.max(1, frameSize));
            else if (binaryBuffer.remaining() < frameSize) {
                int required = binaryBuffer.position() + frameSize;
                int capacity = binaryBuffer.capacity();
                while (capacity < required) capacity = Math.min(MAX_MESSAGE_SIZE, Math.max(required, Math.max(1, capacity * 2)));
                ByteBuffer expanded = ByteBuffer.allocate(capacity); binaryBuffer.flip(); expanded.put(binaryBuffer); binaryBuffer = expanded;
            }
            binaryBuffer.put(data);
            binarySize += frameSize;
            if (last) {
                binaryBuffer.flip(); byte[] bytes = new byte[binaryBuffer.remaining()]; binaryBuffer.get(bytes); binaryBuffer = null; binarySize = 0;
                try { clientSession.getRemote().sendBytes(ByteBuffer.wrap(bytes)); } catch (Exception e) { logger.debug("Failed to forward backend binary frame", e); }
            }
            socket.request(1); return CompletableFuture.completedFuture(null);
        }
        @Override public CompletionStage<?> onClose(WebSocket socket, int code, String reason) {
            if (connectionId == currentConnectionId) {
                String closeReason = reason == null ? "backend_closed" : reason;
                if (code == 4003 || code == 4004 || code == 4005) {
                    logger.warn(
                            "[Proxy] Backend closed browser with fatal-class code={} reason={}",
                            code,
                            closeReason
                    );
                } else {
                    logger.info(
                            "[Proxy] Backend closed relay code={} reason={}",
                            code,
                            closeReason
                    );
                }
                closeClient(code, closeReason);
            }
            return CompletableFuture.completedFuture(null);
        }
        @Override public void onError(WebSocket socket, Throwable error) {
            if (connectionId == currentConnectionId) {
                logger.warn("[Proxy] Backend websocket error — closing browser: {}", error.toString());
                closeClient(1011, "backend_error");
            }
        }
    }
}
