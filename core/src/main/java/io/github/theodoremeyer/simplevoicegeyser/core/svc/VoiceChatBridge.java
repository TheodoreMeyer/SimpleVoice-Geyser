package io.github.theodoremeyer.simplevoicegeyser.core.svc;

import de.maxhenkel.voicechat.api.Group;
import de.maxhenkel.voicechat.api.VoicechatApi;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.VoicechatServerApi;
import de.maxhenkel.voicechat.api.events.CreateGroupEvent;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.JoinGroupEvent;
import de.maxhenkel.voicechat.api.events.LeaveGroupEvent;
import de.maxhenkel.voicechat.api.events.PlayerStateChangedEvent;
import de.maxhenkel.voicechat.api.events.RemoveGroupEvent;
import de.maxhenkel.voicechat.api.events.VoicechatServerStartedEvent;
import io.github.theodoremeyer.simplevoicegeyser.core.SvgCore;
import io.github.theodoremeyer.simplevoicegeyser.core.server.packets.GroupsBroadcaster;

/**
 * The Class Bridging with Simple Voice Chat
 */
public class VoiceChatBridge implements VoicechatPlugin {

    private VoicechatServerApi serverApi;

    /**
     * No arg constructor
     */
    public VoiceChatBridge() {}

    @Override
    public String getPluginId() {
        return "SimpleVoice-Geyser";
    }

    @Override
    public void registerEvents(EventRegistration registration) {
        SvgCore.getLogger().warning("[VCBridge] Registering events...");
        registration.registerEvent(VoicechatServerStartedEvent.class, this::onVoicechatStarted);
        registration.registerEvent(CreateGroupEvent.class, this::onGroupCreated);
        registration.registerEvent(RemoveGroupEvent.class, this::onGroupRemoved);
        // Membership changes (in-game SVC or SVG) must refresh web group member lists promptly.
        registration.registerEvent(JoinGroupEvent.class, this::onGroupMembershipChanged);
        registration.registerEvent(LeaveGroupEvent.class, this::onGroupMembershipChanged);
        registration.registerEvent(PlayerStateChangedEvent.class, this::onPlayerStateChanged);
    }

    @Override
    public void initialize(VoicechatApi api) {
        SvgCore.getLogger().info("[VCBridge] VoiceChat API initialized");
    }

    private void onVoicechatStarted(VoicechatServerStartedEvent event) {
        serverApi = event.getVoicechat();
        SvgCore.getLogger().info("[VCBridge] Voice chat server started: " + serverApi);
        for (Group group : serverApi.getGroups()) {
            SvgCore.getGroupManager().addGroup(group, false);
            SvgCore.getLogger().info("[VCBridge] Loaded group: " + group.getName());
        }
        GroupsBroadcaster.broadcast();
    }

    private void onGroupCreated(CreateGroupEvent event) {
        Group group = event.getGroup();
        if (group != null) {
            SvgCore.getGroupManager().addGroup(group, true);
        }
    }

    private void onGroupRemoved(RemoveGroupEvent event) {
        Group group = event.getGroup();
        if (group != null) {
            SvgCore.getGroupManager().removeGroup(group);
        }
    }

    private void onGroupMembershipChanged(JoinGroupEvent event) {
        GroupsBroadcaster.broadcast();
    }

    private void onGroupMembershipChanged(LeaveGroupEvent event) {
        GroupsBroadcaster.broadcast();
    }

    private void onPlayerStateChanged(PlayerStateChangedEvent event) {
        // Covers group join/leave paths that may not emit Join/LeaveGroupEvent on every SVC build.
        GroupsBroadcaster.broadcast();
    }

    /**
     * Get the Server API of SVC
     * @return the server API, or null if the server hasn't started yet.
     */
    public VoicechatServerApi getVcServerApi() {
        return serverApi;
    }
}
