package io.github.theodoremeyer.simplevoicegeyser.velocity.proxy;

import io.github.theodoremeyer.simplevoicegeyser.velocity.VelocityPlugin;
import org.eclipse.jetty.websocket.api.Session;
import org.json.JSONObject;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/** State belonging to one authenticated browser/player session. */
public final class PlayerState {
    private final VelocityPlugin plugin;
    private final UUID uuid;
    private final String username;
    private final BackendRelay relay;

    private JSONObject joinRequest;
    private JSONObject capabilitiesRequest;
    private String backendUrl;
    private volatile ProxyGroupIntent groupIntent;
    private final AtomicBoolean restoreGroupAfterConnect = new AtomicBoolean(false);

    public PlayerState(Session clientSession, VelocityPlugin plugin, UUID uuid, String username) {
        this.plugin = plugin;
        this.uuid = uuid;
        this.username = username;
        this.relay = new BackendRelay(clientSession, plugin.getLogger(), this::onBackendText);
    }

    public UUID uuid() {
        return uuid;
    }

    public BackendRelay relay() {
        return relay;
    }

    public JSONObject joinRequest() {
        return joinRequest;
    }

    public boolean isOn(String url) {
        return url != null && url.equals(backendUrl);
    }

    public void setJoinRequest(JSONObject request) {
        this.joinRequest = request;
    }

    public void setCapabilitiesRequest(JSONObject request) {
        this.capabilitiesRequest = request;
        relay.updateCapabilitiesPayload(request == null ? null : request.toString());
    }

    /**
     * Remember the group this browser session should recreate/rejoin after a backend switch.
     *
     * @param intent group intent, or {@code null} to clear (leave)
     */
    public void setGroupIntent(ProxyGroupIntent intent) {
        this.groupIntent = intent != null && intent.isValid() ? intent : null;
    }

    public ProxyGroupIntent groupIntent() {
        return groupIntent;
    }

    public void connect(String clientName, String backendUrl) {
        this.backendUrl = backendUrl;
        restoreGroupAfterConnect.set(false);
        relay.connect(backendUrl, buildJoinPayload(clientName).toString());
    }

    /** Move the authenticated session to another backend and resend its handshake. */
    public void changeBackend(String clientName, String backendUrl) {
        if (joinRequest != null && !isOn(backendUrl)) {
            restoreGroupAfterConnect.set(groupIntent != null && groupIntent.isValid());
            relay.updateJoinPayload(buildJoinPayload(clientName).toString());
            if (capabilitiesRequest != null) {
                relay.updateCapabilitiesPayload(capabilitiesRequest.toString());
            }
            relay.reconnect(backendUrl);
            this.backendUrl = backendUrl;
        }
    }

    public void close(int code, String reason) {
        restoreGroupAfterConnect.set(false);
        relay.close(code, reason);
    }

    private JSONObject buildJoinPayload(String clientName) {
        JSONObject join = new JSONObject(joinRequest.toString());
        join.put("password", "");
        join.put("proxyToken", plugin.createProxyToken(uuid, username, clientName));
        return join;
    }

    private void onBackendText(String text) {
        if (text == null || text.isBlank() || !text.trim().startsWith("{")) {
            return;
        }
        if (!restoreGroupAfterConnect.get()) {
            return;
        }
        try {
            JSONObject json = new JSONObject(text);
            String type = json.optString("type", "");
            // First groups snapshot after auth means the backend join finished.
            if (!"groups".equals(type)) {
                return;
            }
            if (!restoreGroupAfterConnect.compareAndSet(true, false)) {
                return;
            }
            ProxyGroupIntent intent = groupIntent;
            if (intent == null || !intent.isValid()) {
                return;
            }
            String current = json.isNull("current") ? "" : json.optString("current", "").trim();
            if (!current.isEmpty() && current.equalsIgnoreCase(intent.name())) {
                return;
            }
            // Prefer create when this browser made the group so it exists for Java SVC
            // joiners on the new backend; always follow with join so an already-existing
            // same-named group still gets this player in.
            if (intent.preferCreate()) {
                relay.forwardText(buildCreatePayload(intent).toString());
            }
            relay.forwardText(buildJoinPayload(intent).toString());
            plugin.getLogger().info(
                    "[Proxy] Restored group '" + intent.name() + "' for " + username
                            + " after server switch (" + (intent.preferCreate() ? "create+join" : "join") + ")"
            );
        } catch (Exception e) {
            plugin.getLogger().debug("[Proxy] Failed to restore group after backend switch", e);
            restoreGroupAfterConnect.set(false);
        }
    }

    private static JSONObject buildCreatePayload(ProxyGroupIntent intent) {
        JSONObject payload = new JSONObject();
        payload.put("type", "create_group");
        payload.put("name", intent.name());
        payload.put("password", intent.password());
        payload.put("groupType", intent.groupType());
        return payload;
    }

    private static JSONObject buildJoinPayload(ProxyGroupIntent intent) {
        JSONObject payload = new JSONObject();
        payload.put("type", "join_group");
        payload.put("name", intent.name());
        payload.put("password", intent.password());
        return payload;
    }
}
