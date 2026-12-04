package io.github.theodoremeyer.simplevoicegeyser.core.server.packets;

import io.github.theodoremeyer.simplevoicegeyser.common.ConnectionStates;
import io.github.theodoremeyer.simplevoicegeyser.core.SvgCore;
import io.github.theodoremeyer.simplevoicegeyser.core.server.servlets.JettyWebSocket;
import io.github.theodoremeyer.simplevoicegeyser.core.session.SessionNegotiation;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.Set;

/** Receives the client's session information and required feature capabilities. */
public final class CapabilitiesPacket implements Packet {
    /** Creates the capabilities packet handler. */
    public CapabilitiesPacket() {}

    @Override public String getType() { return "capabilities"; }

    @Override
    public void handle(JettyWebSocket socket, JSONObject json) {
        if (socket.getSessionNegotiation() != null) {
            reject(socket, "Session capabilities have already been reported.", "duplicate_capabilities", false);
            return;
        }
        JSONObject audio = json.optJSONObject("audio");
        if (audio == null) {
            reject(socket, "Invalid capabilities payload.", "invalid_capabilities");
            return;
        }
        Set<String> capabilities = new HashSet<>();
        if (audio.optBoolean("opusMic", false)) capabilities.add("opus-mic");
        JSONObject decoder = audio.optJSONObject("decoder");
        if (audio.optBoolean("supportsOpusDecoder", false)
                || (decoder != null && (decoder.optBoolean("opusWasm", false) || decoder.optBoolean("webCodecs", false)))) {
            capabilities.add("opus-decode");
        }
        if (audio.optBoolean("secureContext", false)) capabilities.add("secure-context");
        if (audio.optBoolean("supportsSenderUuid", false)) capabilities.add("sender-uuid");

        String serverVersion = json.optString("serverVersion", "").trim();
        String gitHash = json.optString("serverBuild", "").trim();
        if (serverVersion.isEmpty() || gitHash.isEmpty()) {
            reject(socket, "Client session information is incomplete.", "invalid_session_info");
            return;
        }
        if (socket.getConnection() != null) {
            var identity = socket.getConnection().getClientIdentity();
            if (identity != null && (!identity.serverVersion().equals(serverVersion)
                    || (!identity.serverBuild().isBlank() && !identity.serverBuild().equals(gitHash)))) {
                reject(socket, "Session information does not match the join request.", "session_info_mismatch");
                return;
            }
        }
        SessionNegotiation negotiation = new SessionNegotiation(serverVersion, gitHash, capabilities);
        socket.setSessionNegotiation(negotiation);

        // Secure Context is usually required for Opus Encoding/Decoding, but workarounds exist, so we will not enforce it for now.
        // It also allows for other client implementations that may not support Secure Context, but still support Opus Encoding/Decoding.
        if (!negotiation.supportsAll(Set.of("opus-mic", "opus-decode", "sender-uuid"))) {
            reject(socket, "This client must support the current Opus audio protocol.", "required_capabilities_missing");
            return;
        }
        JSONObject ack = new JSONObject().put("type", "capabilities_ack");
        if (!socket.sendJson(ack)) SvgCore.getLogger().debug("WebSocket: Failed to send capabilities ack");
    }

    private static void reject(JettyWebSocket socket, String message, String reason) {
        reject(socket, message, reason, true);
    }

    private static void reject(JettyWebSocket socket, String message, String reason, boolean closeSession) {
        socket.sendRaw(ConnectionStates.MessageType.ERROR, message, closeSession);

        if (closeSession && socket.getSession() != null && socket.getSession().isOpen()) {
            socket.getSession().close(ConnectionStates.DisconnectCodes.FATAL_ERROR.getCode(), reason);
        }
    }
}
