/**
 * Public event names for custom UIs wiring into {@link SvgClient}.
 * UI may only listen — never emit these from the page.
 *
 * @typedef {"outdated"|"fatal"|"server_shutdown"|"timeout"|"no_reconnect"|"normal"} DisconnectType
 *
 * @typedef {object} ClientConnectingPayload
 * @property {string} [username] Login name from the connect attempt, when known.
 * @property {boolean} [waitingForMinecraft] True while the server is holding a pending Minecraft join.
 * @property {number} [joinTimeoutSeconds] Seconds remaining / configured for the Minecraft join wait.
 *
 * @typedef {object} ClientConnectedPayload
 * @property {string} [username] Display name after the capability handshake.
 * @property {string|null} [uuid] Player UUID when the server sent one.
 * @property {boolean} [waitingForMinecraft] Always false on a successful join.
 *
 * @typedef {object} ClientDisconnectedPayload
 * @property {DisconnectType} disconnectType Classified close reason (no websocket codes).
 * @property {string} [disconnectDetail] Extra text for alerts (for example the shutdown reason).
 *
 * @typedef {object} MessagePayload
 * @property {"json"|"text"} type Incoming frame kind.
 * @property {boolean} [fatalAuthError] True when the server marked the session fatal.
 * @property {string} [packetType] Lowercased JSON packet type.
 * @property {string} [msg] Lowercased JSON message body.
 * @property {string} [eventType] Raw websocket event type for non-JSON frames.
 * @property {*} [eventData] Raw websocket data for non-JSON frames.
 *
 * @typedef {Array<{uuid?: string, name?: string}>|*} VoicePlayersPayload
 *
 * @typedef {object} GroupsPayload
 * @property {Array<{name: string, type?: string, hasPassword?: boolean}>} groups
 * @property {string|null} current
 * @property {Array<{uuid: string, name: string, self?: boolean}>} members
 * @property {string|null} [currentType]
 * @property {boolean} [currentHasPassword]
 *
 * @typedef {object} LeaveVcPayload
 * @property {DisconnectType} [disconnectType] Classified close reason (no websocket codes).
 *
 * @typedef {boolean} DeafenStatePayload True when receive audio is deafened.
 *
 * @typedef {object} SpeakingChangePayload
 * @property {string} [uuid]
 * @property {boolean} [speaking]
 *
 * @typedef {object} VolumesChangePayload
 * Receive-volume preference snapshot (master / other / per-player).
 *
 * @typedef {number} VadEnergyPayload Mic energy sample for the VAD meter.
 *
 * @typedef {object} LogPayload
 * @property {string} [level] `"info"` | `"warn"` | `"error"` when set by the client.
 * @property {string} message Log line.
 * @property {string|null} [html] Optional HTML for chat lines from the server.
 * @property {*} [error] Original error object when the client reports a failure.
 *
 * @typedef {boolean} AudioStatePayload True when transmit audio is on (VAD unmuted or PTT held).
 *
 * @typedef {"ptt"|"voice"} TransmitModePayload Current transmit mode (`client.voice.PTT` / `VAD`).
 */

export const Event = Object.freeze({
    /** Incoming server JSON / text frames. Payload: {@link MessagePayload} */
    MESSAGE: "message",
    /** Voice-player roster. Payload: {@link VoicePlayersPayload} */
    VOICE_PLAYERS: "voicePlayers",
    SELF_SKIN: "selfSkin",
    LOCAL_SPEAKING_CHANGE: "localSpeakingChange",
    /** Group list / membership. Payload: {@link GroupsPayload} */
    GROUPS: "groups",
    /** Fired when the voice session ends (leave / kick / close). Payload: {@link LeaveVcPayload} */
    LEAVE_VC: "leaveVc",
    /** A player started or stopped speaking. Payload: {@link SpeakingChangePayload} */
    SPEAKING_CHANGE: "speakingChange",
    /** Receive volumes changed. Payload: {@link VolumesChangePayload} */
    VOLUMES_CHANGE: "volumesChange",

    /**
     * Connect attempt started, or waiting for Minecraft / voice chat.
     * Payload: {@link ClientConnectingPayload}
     */
    CLIENT_CONNECTING: "CLIENT_CONNECTING",
    /**
     * Fully joined after the capability handshake; audio is ready.
     * Payload: {@link ClientConnectedPayload}
     */
    CLIENT_CONNECTED: "CLIENT_CONNECTED",
    /**
     * Session ended, auth failed, or the socket closed.
     * Payload: {@link ClientDisconnectedPayload}
     */
    CLIENT_DISCONNECTED: "CLIENT_DISCONNECTED",

    /** Mic energy for the VAD meter. Payload: {@link VadEnergyPayload} */
    On_VAD_ENERGY_CHANGE: "On_VAD_ENERGY_CHANGE",

    /** Library log line (and incoming chat HTML). Payload: {@link LogPayload} */
    LOG: "LOG",

    /**
     * Transmit audio on/off changed. Payload: {@link AudioStatePayload}
     * (`true` = unmuted in VAD or PTT held).
     */
    AUDIO_STATE_CHANGED: "AUDIO_STATE_CHANGED",

    /** Transmit mode changed. Payload: {@link TransmitModePayload} */
    TRANSMIT_MODE_CHANGED: "TRANSMIT_MODE_CHANGED",

    /** Receive deafen on/off. Payload: {@link DeafenStatePayload} */
    DEAFEN_STATE_CHANGED: "DEAFEN_STATE_CHANGED"
});
