import assert from "node:assert/strict";
import {Event} from "../../../../web/lib/js/events.js";
import {SvgClient} from "../../../../web/lib/js/client.js";
import {classifyDisconnect} from "../../../../web/lib/js/websocket.js";
import {sanitizeWebConfig} from "../../../../web/lib/js/config.js";

assert.equal(Event.LEAVE_VC, "leaveVc");
assert.equal(Event.STATUS_CHANGE, undefined);
assert.equal(Event.CLIENT_DISCONNECT, undefined);
assert.equal(Event.Client_Connect_Start, undefined);
assert.equal(Event.Client_Connected, undefined);
assert.equal(Event.CLIENT_CONNECTING, "CLIENT_CONNECTING");
assert.equal(Event.CLIENT_CONNECTED, "CLIENT_CONNECTED");
assert.equal(Event.CLIENT_DISCONNECTED, "CLIENT_DISCONNECTED");
assert.equal(Event.AUDIO_STATE_CHANGED, "AUDIO_STATE_CHANGED");
assert.equal(Event.TRANSMIT_MODE_CHANGED, "TRANSMIT_MODE_CHANGED");
assert.equal(Event.DEAFEN_STATE_CHANGED, "DEAFEN_STATE_CHANGED");
assert.equal(Event.On_VAD_ENERGY_CHANGE, "On_VAD_ENERGY_CHANGE");
assert.equal(Event.LOG, "LOG");

assert.equal(SvgClient.prototype.Event.LEAVE_VC, Event.LEAVE_VC);
assert.equal(typeof SvgClient.Event, "undefined", "Event must not be a SvgClient static");
assert.equal(typeof SvgClient.callEvent, "undefined");
assert.equal(typeof SvgClient.prototype.DisconnectPolicy, "undefined");
assert.equal(typeof SvgClient.prototype.SKIN_FALLBACK, "undefined");

const client = new SvgClient();
assert.equal(client.Event.CLIENT_DISCONNECTED, Event.CLIENT_DISCONNECTED);
assert.ok(client.voice);
assert.equal(client.voice.PTT, "ptt");
assert.equal(client.voice.VAD, "voice");
assert.equal(typeof client.voice.audioOn, "function");
assert.equal(typeof client.voice.audioOff, "function");
assert.equal(typeof client.voice.toggleAudio, "function");
assert.equal(typeof client.voice.setMic, "function");
assert.equal(typeof client.hasPendingHandoff, "function");
assert.equal(typeof client.getSavedLogin, "function");
assert.equal(typeof client.mcHeadsUrl, "function");
assert.equal(client.mcHeadsUrl("", "avatar", 32), "");
assert.equal(typeof client.getGamepadFamily, "function");
assert.equal(client.getGamepadFamily("Xbox Controller"), "xbox");
assert.equal(typeof client.getGamepadButtonName, "undefined");
assert.equal(typeof client.setMicIndicator, "undefined");
assert.equal(typeof client.startMic, "undefined");

let saw = false;
client.registerEvent("notARealEvent", () => {
    saw = true;
});
assert.equal(saw, false, "raw strings must not register as public events");

assert.equal(classifyDisconnect(4008), "outdated");
assert.equal(classifyDisconnect(4003), "fatal");
assert.equal(classifyDisconnect(4006), "server_shutdown");
assert.equal(classifyDisconnect(4002), "timeout");
assert.equal(classifyDisconnect(4001), "no_reconnect");
assert.equal(classifyDisconnect(1000), "normal");
assert.equal(classifyDisconnect(undefined, "auth_rejected"), "fatal");

const cfg = sanitizeWebConfig({
    defaultLanguage: "EN-us",
    serverName: "  Test  ",
    joinTimeoutSeconds: 0,
    defaultTheme: "nope",
    authType: "token"
});
assert.equal(cfg.defaultLanguage, "en");
assert.equal(cfg.serverName, "Test");
assert.equal(cfg.joinTimeoutSeconds, 1);
assert.equal(cfg.defaultTheme, "light");
assert.equal(cfg.authType, "token");

console.log("client-events.test.mjs ok");
