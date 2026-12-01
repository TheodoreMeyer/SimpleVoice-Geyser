package io.github.theodoremeyer.simplevoicegeyser.velocity.proxy;

import io.github.theodoremeyer.simplevoicegeyser.velocity.VelocityPlugin;
import org.eclipse.jetty.websocket.api.Session;
import org.json.JSONObject;

import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/** State belonging to one authenticated browser/player session. */
public final class PlayerState {
    private static final long GROUP_RESTORE_WINDOW_MS = 20_000L;
    private static final int GROUP_RESTORE_MAX_ATTEMPTS = 8;
    private static final long GROUP_RESTORE_FIRST_DELAY_MS = 750L;
    private static final long GROUP_RESTORE_RETRY_DELAY_MS = 1500L;

    private final VelocityPlugin plugin;
    private final UUID uuid;
    private final String username;
    private final BackendRelay relay;

    private JSONObject joinRequest;
    private JSONObject capabilitiesRequest;
    private String backendUrl;
    private volatile ProxyGroupIntent groupIntent;
    private final AtomicBoolean restoreGroupAfterConnect = new AtomicBoolean(false);
    private final AtomicLong restoreDeadlineMs = new AtomicLong(0L);
    private final AtomicInteger restoreAttempts = new AtomicInteger(0);

    public PlayerState(Session clientSession, VelocityPlugin plugin, UUID uuid, String username) {
        this.plugin = plugin;
        this.uuid = uuid;
        this.username = username;
        this.relay = new BackendRelay(clientSession, plugin.getLogger(), this::onBackendText);
    }

    public UUID uuid() {
        return uuid;
    }

    public String username() {
        return username;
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
        clearGroupRestore();
        relay.connect(backendUrl, buildJoinPayload(clientName).toString());
    }

    /** Move the authenticated session to another backend and resend its handshake. */
    public void changeBackend(String clientName, String backendUrl) {
        if (joinRequest != null && !isOn(backendUrl)) {
            beginGroupRestore();
            relay.updateJoinPayload(buildJoinPayload(clientName).toString());
            if (capabilitiesRequest != null) {
                relay.updateCapabilitiesPayload(capabilitiesRequest.toString());
            }
            relay.reconnect(backendUrl);
            this.backendUrl = backendUrl;
        }
    }

    public void close(int code, String reason) {
        clearGroupRestore();
        relay.close(code, reason);
    }

    private JSONObject buildJoinPayload(String clientName) {
        JSONObject join = new JSONObject(joinRequest.toString());
        join.put("password", "");
        join.put("proxyToken", plugin.createProxyToken(uuid, username, clientName));
        return join;
    }

    private void beginGroupRestore() {
        ProxyGroupIntent intent = groupIntent;
        if (intent == null || !intent.isValid()) {
            clearGroupRestore();
            return;
        }
        restoreAttempts.set(0);
        restoreDeadlineMs.set(System.currentTimeMillis() + GROUP_RESTORE_WINDOW_MS);
        restoreGroupAfterConnect.set(true);
        plugin.getLogger().info(
                "[Proxy] Will restore group '" + intent.name() + "' for " + username
                        + " after server switch ("
                        + (intent.preferCreate() ? "create then join" : "join")
                        + ", password=" + (intent.password().isEmpty() ? "no" : "yes") + ")"
        );
        plugin.getScheduler().schedule(this::restoreGroupTick, GROUP_RESTORE_FIRST_DELAY_MS, TimeUnit.MILLISECONDS);
    }

    private void clearGroupRestore() {
        restoreGroupAfterConnect.set(false);
        restoreDeadlineMs.set(0L);
        restoreAttempts.set(0);
    }

    private void restoreGroupTick() {
        if (!restoreGroupAfterConnect.get()) {
            return;
        }
        ProxyGroupIntent intent = groupIntent;
        if (intent == null || !intent.isValid()) {
            clearGroupRestore();
            return;
        }

        long deadline = restoreDeadlineMs.get();
        if (deadline > 0L && System.currentTimeMillis() > deadline) {
            plugin.getLogger().warn(
                    "[Proxy] Gave up restoring group '" + intent.name() + "' for "
                            + username + " after server switch (timeout)"
            );
            clearGroupRestore();
            return;
        }

        int attempt = restoreAttempts.incrementAndGet();
        if (attempt > GROUP_RESTORE_MAX_ATTEMPTS) {
            plugin.getLogger().warn(
                    "[Proxy] Gave up restoring group '" + intent.name() + "' for "
                            + username + " after server switch (max attempts)"
            );
            clearGroupRestore();
            return;
        }

        // First attempt may recreate; later attempts always join with the remembered password.
        if (intent.preferCreate() && attempt == 1) {
            relay.forwardText(buildCreatePayload(intent).toString());
            plugin.getLogger().info(
                    "[Proxy] Restoring group '" + intent.name() + "' for " + username
                            + " via create (attempt " + attempt + ")"
            );
        } else {
            relay.forwardText(buildJoinGroupPayload(intent).toString());
            plugin.getLogger().info(
                    "[Proxy] Restoring group '" + intent.name() + "' for " + username
                            + " via join (attempt " + attempt + ")"
            );
        }

        if (restoreGroupAfterConnect.get()) {
            plugin.getScheduler().schedule(this::restoreGroupTick, GROUP_RESTORE_RETRY_DELAY_MS, TimeUnit.MILLISECONDS);
        }
    }

    private void onBackendText(String text) {
        if (text == null || text.isBlank() || !text.trim().startsWith("{")) {
            return;
        }
        try {
            JSONObject json = new JSONObject(text);
            logBackendFatalIfPresent(json);

            if (!restoreGroupAfterConnect.get()) {
                return;
            }
            if (!"groups".equals(json.optString("type", ""))) {
                return;
            }

            ProxyGroupIntent intent = groupIntent;
            if (intent == null || !intent.isValid()) {
                clearGroupRestore();
                return;
            }

            String current = json.isNull("current") ? "" : json.optString("current", "").trim();
            if (!current.isEmpty() && current.equalsIgnoreCase(intent.name())) {
                plugin.getLogger().info(
                        "[Proxy] Group '" + intent.name() + "' restored for "
                                + username + " after server switch"
                );
                clearGroupRestore();
            }
        } catch (Exception e) {
            plugin.getLogger().debug("[Proxy] Failed reading backend text during group restore", e);
        }
    }

    private void logBackendFatalIfPresent(JSONObject json) {
        boolean fatal = json.optBoolean("fatal", false);
        if (!fatal) {
            return;
        }
        String type = json.optString("type", "unknown");
        String message = json.optString("message", json.optString("msg", ""));
        plugin.getLogger().warn(
                "[Proxy] Backend fatal for " + username
                        + " type=" + type
                        + " message=" + message
                        + " backend=" + backendUrl
        );
    }

    private static JSONObject buildCreatePayload(ProxyGroupIntent intent) {
        JSONObject payload = new JSONObject();
        payload.put("type", "create_group");
        payload.put("name", intent.name());
        payload.put("password", intent.password());
        payload.put("groupType", intent.groupType());
        return payload;
    }

    private static JSONObject buildJoinGroupPayload(ProxyGroupIntent intent) {
        JSONObject payload = new JSONObject();
        payload.put("type", "join_group");
        payload.put("name", intent.name());
        payload.put("password", intent.password());
        return payload;
    }
}
