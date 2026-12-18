import {SvgWebSocket} from "./websocket.js";
import {SvgAudio} from "./audio/audio.js";
import {Logger} from "./utils/logger.js";
import {CallableEvent, Event} from "./events.js";
import {onSpeakingChange, onVolumesChange} from "./audio/receive-volumes.js";
import * as ReceiveVolumes from "./audio/receive-volumes.js";
import * as SkinUrl from "./skin-url.js";
import * as Gamepad from "./gamepad.js";
import * as SessionHandoff from "./session-handoff.js";

/**
 * @import {SvgClientOptions, AudioRuntime} from "./utils/types.js"
 */

export {Event, CallableEvent};

const PUBLIC_EVENT_NAMES = new Set([
    ...Object.values(Event),
    ...Object.values(CallableEvent)
]);

/**
 * UI-independent SVG protocol client (audio + websocket).
 * Default UI loads {@code /svg.js} and uses only this public surface.
 *
 * @example
 * const client = new SvgClient();
 * client.registerEvent(SvgClient.Event.LEAVE_VC, () => { ... });
 * await client.start();
 * client.connect(username, password, onStatus);
 */
export class SvgClient {

    /**
     * @param {SvgClientOptions} [options]
     */
    constructor(options = {}) {
        /** @private */
        this.audioController = null;
        /** @type {AudioRuntime|null} */
        this.audioRuntime = null;
        this.options = options;
        /** @private */
        this.webSocketController = null;
        /** @type {"password"|"token"|"both"} */
        this.authType = ["token", "both"].includes(options.authType) ? options.authType : "password";
        /** @type {Map<string, Set<Function>>} */
        this.#hostListeners = new Map();
        this.#wired = false;
    }

    #hostListeners;
    #wired;

    /**
     * Initializes audio + websocket only. Mount UI afterwards.
     *
     * @returns {Promise<void>}
     */
    async start() {
        this.audioController = new SvgAudio();
        this.webSocketController = new SvgWebSocket(this.audioController);
        this.webSocketController.setAuthType(this.authType);

        try {
            this.audioRuntime = await this.audioController.initAudio();
        } catch (error) {
            console.error(
                "Audio initialization failed, running in degraded mode.",
                error
            );
        }

        this.webSocketController.initWebSocket();
        this.#wireBuiltinEvents();
    }

    /**
     * Server auth mode from /web/config ({@code password}|{@code token}|{@code both}).
     * Call before {@link connect} so /auth request body matches the server.
     *
     * @param {"password"|"token"|"both"|string} authType
     */
    setAuthType(authType) {
        this.authType = ["token", "both"].includes(authType) ? authType : "password";
        this.webSocketController?.setAuthType(this.authType);
    }

    /**
     * Subscribe to a public client/protocol event (descriptor only).
     *
     * @param {string} eventName {@link Event} / {@link CallableEvent} value
     * @param {Function} handler
     * @param {boolean} [persistsAfterConnection=true]
     */
    registerEvent(eventName, handler, persistsAfterConnection = true) {
        if (typeof handler !== "function") {
            return;
        }
        if (!PUBLIC_EVENT_NAMES.has(eventName)) {
            console.warn(`SvgClient.registerEvent: unknown public event "${eventName}"`);
            return;
        }
        if (!this.#hostListeners.has(eventName)) {
            this.#hostListeners.set(eventName, new Set());
        }
        this.#hostListeners.get(eventName).add(handler);

        // Public Event.* values are bridged via #emitHost after start();
        // host listeners always persist across connect().
        void persistsAfterConnection;
    }

    /**
     * @param {string} eventName
     * @param {Function} handler
     */
    unregisterEvent(eventName, handler) {
        const listeners = this.#hostListeners.get(eventName);
        if (!listeners) {
            return;
        }
        listeners.delete(handler);
    }

    /**
     * Emit a callable host event (and notify registerEvent listeners).
     *
     * @param {string} eventName {@link CallableEvent} value
     * @param {*} [payload]
     */
    callEvent(eventName, payload) {
        if (!PUBLIC_EVENT_NAMES.has(eventName)) {
            console.warn(`SvgClient.callEvent: unknown public event "${eventName}"`);
            return;
        }
        const listeners = this.#hostListeners.get(eventName);
        if (!listeners) {
            return;
        }
        for (const handler of listeners) {
            try {
                handler(payload);
            } catch (e) {
                console.error(`SvgClient callEvent(${eventName}) handler failed`, e);
            }
        }
    }

    // --- WebSocket façade ---

    /**
     * @param {string} username
     * @param {string} password
     * @param {Function} [onStatusChange]
     */
    connect(username, password, onStatusChange) {
        this.webSocketController?.connect(username, password, onStatusChange);
    }

    /**
     * Resume with a short-lived /auth ticket (pop-out handoff).
     *
     * @param {string} username
     * @param {string} ticket
     * @param {Function} [onStatusChange]
     */
    connectWithTicket(username, ticket, onStatusChange) {
        this.webSocketController?.connectWithTicket(username, ticket, onStatusChange);
    }

    disconnect() {
        this.webSocketController?.disconnect();
    }

    /** @returns {boolean} */
    isConnected() {
        return !!this.webSocketController?.isConnected();
    }

    /** @returns {boolean} */
    isWaitingForMinecraft() {
        return !!this.webSocketController?.isWaitingForMinecraft();
    }

    /** @returns {boolean} */
    shouldCancelJoinAction() {
        return !!this.webSocketController?.shouldCancelJoinAction();
    }

    /** @returns {{username: string, password: string}|null} */
    getLastCredentials() {
        return this.webSocketController?.lastCredentials ?? null;
    }

    /** @returns {string|null} */
    getLastTicket() {
        return this.webSocketController?.lastTicket ?? null;
    }

    /** @returns {number} epoch ms when {@link getLastTicket} was issued */
    getLastTicketIssuedAt() {
        return this.webSocketController?.lastTicketIssuedAt ?? 0;
    }

    /**
     * @param {string} msg
     */
    sendChat(msg) {
        this.webSocketController?.sendChat(msg);
    }

    /**
     * @param {string} name
     * @param {string} [password]
     */
    joinGroup(name, password) {
        this.webSocketController?.joinGroup(name, password);
    }

    leaveGroup() {
        this.webSocketController?.leaveGroup();
    }

    /**
     * @param {string} name
     * @param {string} [password]
     * @param {string} [type]
     */
    createGroup(name, password, type) {
        this.webSocketController?.createGroup(name, password, type);
    }

    // --- Audio façade ---

    /** @returns {AudioRuntime|null} */
    getAudioRuntime() {
        return this.audioRuntime || this.audioController?.getAudioRuntime() || null;
    }

    /** @returns {Promise<{mics: MediaDeviceInfo[], speakers: MediaDeviceInfo[]}>} */
    getAudioDevices() {
        return this.audioController.getAudioDevices();
    }

    /**
     * @param {string} deviceId
     * @returns {Promise<void>}
     */
    setOutputDevice(deviceId) {
        return this.audioController.setOutputDevice(deviceId);
    }

    /**
     * @param {string} [deviceId]
     * @returns {Promise<void>}
     */
    startMic(deviceId) {
        return this.audioController.startMic(deviceId);
    }

    /**
     * @param {string} [deviceId]
     * @returns {Promise<void>}
     */
    switchMic(deviceId) {
        return this.audioController.switchMic(deviceId);
    }

    stopMic() {
        this.audioController?.stopMic();
    }

    /** @returns {boolean} */
    toggleMute() {
        return this.audioController.toggleMute();
    }

    /**
     * @param {HTMLElement|null} el
     */
    setMicIndicator(el) {
        this.audioController?.setMicIndicator(el);
    }

    /**
     * @param {() => string} provider
     */
    setTransmitModeProvider(provider) {
        this.audioController?.setTransmitModeProvider(provider);
    }

    /**
     * @param {() => boolean} provider
     */
    setPttActiveProvider(provider) {
        this.audioController?.setPttActiveProvider(provider);
    }

    /**
     * @param {number} start
     * @param {number} stop
     */
    setVadThreshold(start, stop) {
        this.audioController?.setVadThreshold(start, stop);
    }

    /**
     * @param {number} db
     */
    setInputGainDb(db) {
        this.audioController?.setInputGainDb(db);
    }

    /**
     * @param {(energy: number) => void} cb
     */
    setEnergyCallback(cb) {
        this.audioController?.setEnergyCallback(cb);
    }

    #wireBuiltinEvents() {
        if (this.#wired || !this.webSocketController) {
            return;
        }
        this.#wired = true;

        this.webSocketController.addEventListener("statusChange", (status) => {
            this.#emitHost(Event.STATUS_CHANGE, status);
            if (status?.reason === "left the game"
                || status?.code === 4003
                || status?.code === 1000
                || status?.code === 1001) {
                this.#emitHost(Event.LEAVE_VC, status);
            }
        }, true);

        this.webSocketController.addEventListener("message", (data) => {
            this.#emitHost(Event.MESSAGE, data);
        }, true);
        this.webSocketController.addEventListener("voicePlayers", (data) => {
            this.#emitHost(Event.VOICE_PLAYERS, data);
        }, true);
        this.webSocketController.addEventListener("groups", (data) => {
            this.#emitHost(Event.GROUPS, data);
        }, true);

        onSpeakingChange((payload) => this.#emitHost(Event.SPEAKING_CHANGE, payload));
        onVolumesChange((payload) => this.#emitHost(Event.VOLUMES_CHANGE, payload));
    }

    #emitHost(eventName, payload) {
        const listeners = this.#hostListeners.get(eventName);
        if (!listeners) {
            return;
        }
        for (const handler of listeners) {
            try {
                handler(payload);
            } catch (e) {
                console.error(`SvgClient event ${eventName} handler failed`, e);
            }
        }
    }
}

// --- Public static surface (also available as SvgClient.* after /svg.js) ---

SvgClient.Event = Event;
SvgClient.CallableEvent = CallableEvent;
SvgClient.Logger = Logger;
SvgClient.DisconnectPolicy = SvgWebSocket.DisconnectPolicy;
SvgClient.DEFAULT_VAD_START = SvgAudio.DEFAULT_VAD_START;
SvgClient.DEFAULT_VAD_STOP = SvgAudio.DEFAULT_VAD_STOP;

SvgClient.SKIN_FALLBACK = SkinUrl.SKIN_FALLBACK;
SvgClient.setFloodgateUsernamePrefix = SkinUrl.setFloodgateUsernamePrefix;
SvgClient.mcHeadsUrl = SkinUrl.mcHeadsUrl;
SvgClient.resolveSkinIdentifier = SkinUrl.resolveSkinIdentifier;

SvgClient.getPrefs = ReceiveVolumes.getPrefs;
SvgClient.setMaster = ReceiveVolumes.setMaster;
SvgClient.isDeafened = ReceiveVolumes.isDeafened;
SvgClient.toggleDeafen = ReceiveVolumes.toggleDeafen;
SvgClient.setOther = ReceiveVolumes.setOther;
SvgClient.setPlayer = ReceiveVolumes.setPlayer;
SvgClient.getPlayerPercent = ReceiveVolumes.getPlayerPercent;
SvgClient.getVolumeRows = ReceiveVolumes.getVolumeRows;
SvgClient.isSpeaking = ReceiveVolumes.isSpeaking;
SvgClient.onSpeakingChange = ReceiveVolumes.onSpeakingChange;
SvgClient.onVolumesChange = ReceiveVolumes.onVolumesChange;

SvgClient.getConnectedGamepad = Gamepad.getConnectedGamepad;
SvgClient.getGamepadButtonName = Gamepad.getGamepadButtonName;

SvgClient.createHandoffPayload = SessionHandoff.createHandoffPayload;
SvgClient.takeHandoffTicket = SessionHandoff.takeHandoffTicket;
SvgClient.savedLogin = SvgWebSocket.savedLogin.bind(SvgWebSocket);

if (typeof globalThis !== "undefined") {
    globalThis.SvgClient = SvgClient;
}
