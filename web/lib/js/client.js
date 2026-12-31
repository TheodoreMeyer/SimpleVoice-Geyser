import {SvgWebSocket, classifyDisconnect} from "./websocket.js";
import {SvgAudio} from "./audio/audio.js";
import {Logger} from "./utils/logger.js";
import {Event} from "./events.js";
import {onSpeakingChange, onVolumesChange} from "./audio/receive-volumes.js";
import * as SkinUrl from "./skin-url.js";
import * as Gamepad from "./gamepad.js";
import * as SessionHandoff from "./session-handoff.js";
import {fetchWebConfig, defaultWebConfig} from "./config.js";
import {VoiceController} from "./voice.js";

/**
 * @import {SvgClientOptions} from "./utils/types.js"
 */

export {Event};
export {classifyDisconnect};

const PUBLIC_EVENT_NAMES = new Set(Object.values(Event));

/**
 * UI-independent SVG protocol client (audio + websocket).
 * Default UI loads {@code svg.js} (relative) and uses only this public surface.
 *
 * @example
 * const client = new SvgClient();
 * client.registerEvent(client.Event.LEAVE_VC, () => { ... });
 * await client.load();
 * await client.start();
 * await client.connect({ username, password }, location);
 */
export class SvgClient {

    /**
     * @param {SvgClientOptions} [options]
     */
    constructor(options = {}) {
        /** @private */
        this.audioController = null;
        /** @private */
        this.audioRuntime = null;
        this.options = options;
        /** @private */
        this.webSocketController = null;
        /** @type {"password"|"token"|"both"} */
        this.authType = ["token", "both"].includes(options.authType) ? options.authType : "password";
        /** @type {Map<string, Set<Function>>} */
        this.#hostListeners = new Map();
        this.#wired = false;
        this.#loaded = false;
        this.#connectStatusHandler = null;
        this.#lastConnecting = null;
        this.#joined = false;
        this.#sessionLive = false;

        /** Listen-only event name map (instance — not a static class). */
        this.Event = Event;

        /** @type {import("./config.js").SvgWebConfig} */
        this.config = defaultWebConfig();

        /** @type {VoiceController} */
        this.voice = new VoiceController({
            getAudio: () => this.audioController,
            isJoined: () => this.isJoined(),
            emit: (name, payload) => this.#emitHost(name, payload),
            log: (message, error) => this.#emitHost(Event.LOG, {
                level: error ? "error" : "info",
                message,
                error
            }),
            vadEnergyEvent: Event.On_VAD_ENERGY_CHANGE,
            audioStateEvent: Event.AUDIO_STATE_CHANGED,
            transmitModeEvent: Event.TRANSMIT_MODE_CHANGED,
            deafenStateEvent: Event.DEAFEN_STATE_CHANGED
        });

        Logger.setSink((message, html) => {
            this.#emitHost(Event.LOG, {level: "info", message, html: html ?? null});
        });
    }

    #hostListeners;
    #wired;
    #loaded;
    #connectStatusHandler;
    #lastConnecting;
    #joined;
    #sessionLive;

    /**
     * Load web config + voice prefs from localStorage.
     * Applies floodgate prefix and auth type from config.
     *
     * @param {string|URL|Location} [pageLocation]
     * @returns {Promise<import("./config.js").SvgWebConfig>}
     */
    async load(pageLocation) {
        this.config = await fetchWebConfig(pageLocation);
        this.setAuthType(this.config.authType);
        SkinUrl.setFloodgateUsernamePrefix(this.config.floodgateUsernamePrefix);
        this.voice.loadFromStorage();
        this.#loaded = true;
        return this.config;
    }

    /**
     * Initializes audio + websocket. Calls {@link load} once if not yet loaded.
     *
     * @returns {Promise<void>}
     */
    async start() {
        if (!this.#loaded) {
            await this.load();
        }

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
            this.#emitHost(Event.LOG, {
                level: "error",
                message: "Audio initialization failed, running in degraded mode.",
                error
            });
        }

        if (this.audioRuntime?.degradedReason) {
            this.#emitHost(Event.LOG, {
                level: "warn",
                message: `[Audio] ${this.audioRuntime.degradedReason}`
            });
        }

        this.webSocketController.initWebSocket();
        this.voice.attachAudio();
        await this.voice.applyPreferredSpeaker();
        this.#wireBuiltinEvents();
        this.#emitHost(Event.TRANSMIT_MODE_CHANGED, this.voice.getTransmitMode());
        this.#emitHost(Event.AUDIO_STATE_CHANGED, this.voice.isAudioOn());
        this.#emitHost(Event.DEAFEN_STATE_CHANGED, this.voice.isDeafened());
    }

    /**
     * Floodgate username prefix from web config (empty string allowed).
     * @returns {string}
     */
    getFloodgatePrefix() {
        return SkinUrl.getFloodgateUsernamePrefix();
    }

    /**
     * Server auth mode from web config ({@code password}|{@code token}|{@code both}).
     *
     * @param {"password"|"token"|"both"|string} authType
     */
    setAuthType(authType) {
        this.authType = ["token", "both"].includes(authType) ? authType : "password";
        this.webSocketController?.setAuthType(this.authType);
    }

    /**
     * Subscribe to a public library event (listen only).
     *
     * @param {string} eventName {@link Event} value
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
        void persistsAfterConnection;
        if (eventName === Event.TRANSMIT_MODE_CHANGED) {
            try {
                handler(this.voice.getTransmitMode());
            } catch (e) {
                console.error(`SvgClient event ${eventName} handler failed`, e);
            }
        } else if (eventName === Event.AUDIO_STATE_CHANGED) {
            try {
                handler(this.voice.isAudioOn());
            } catch (e) {
                console.error(`SvgClient event ${eventName} handler failed`, e);
            }
        } else if (eventName === Event.DEAFEN_STATE_CHANGED) {
            try {
                handler(this.voice.isDeafened());
            } catch (e) {
                console.error(`SvgClient event ${eventName} handler failed`, e);
            }
        }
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
     * Connect using form data and optional page location (for relative /auth + handoff).
     * Owns ticket handoff from the URL hash when present.
     *
     * @param {{username?: string, password?: string, secret?: string}} [data]
     * @param {string|URL|Location} [location]
     * @returns {Promise<void>}
     */
    async connect(data = {}, location) {
        if (!this.webSocketController) {
            console.warn("SvgClient.connect: call start() first");
            return;
        }
        if (this.#sessionLive) {
            return;
        }

        const username = String(data.username ?? "");
        const secret = String(data.password ?? data.secret ?? "");

        this.#joined = false;
        this.#sessionLive = true;
        this.#lastConnecting = {username};
        this.#emitHost(Event.CLIENT_CONNECTING, this.#lastConnecting);

        this.#connectStatusHandler = (status) => this.#onConnectStatus(status);

        const handoff = await SessionHandoff.takeHandoffTicket();
        if (handoff?.ticket) {
            this.webSocketController.connectWithTicket(
                username,
                handoff.ticket,
                this.#connectStatusHandler,
                location
            );
            return;
        }

        this.webSocketController.connect(username, secret, this.#connectStatusHandler, location);
    }

    /**
     * Stop mic and disconnect the voice session.
     * Emits {@link Event.CLIENT_DISCONNECTED} when the socket close path does not.
     */
    disconnect() {
        this.voice.audioOff();
        this.stopMic();
        this.webSocketController?.disconnect();
        this.#emitDisconnected({code: 1000, reason: ""});
    }

    /**
     * @param {{code?: number, reason?: string}} [status]
     */
    #emitDisconnected(status = {}) {
        if (!this.#sessionLive && !this.#joined) {
            return;
        }
        this.#sessionLive = false;
        this.#joined = false;
        this.stopMic();
        const disconnectType = classifyDisconnect(status?.code, status?.reason);
        const serverDetail = String(this.webSocketController?.lastDisconnectDetail || "").trim();
        const disconnectDetail = serverDetail || String(status?.reason || "");
        if (this.webSocketController) {
            this.webSocketController.lastDisconnectDetail = "";
        }
        this.#emitHost(Event.CLIENT_DISCONNECTED, {
            disconnectType,
            disconnectDetail
        });
    }

    /**
     * Create a short-lived pop-out handoff id from the current /auth ticket.
     * @returns {string|null}
     */
    preparePopoutHandoff() {
        const ticket = this.webSocketController?.lastTicket;
        const issuedAt = this.webSocketController?.lastTicketIssuedAt ?? 0;
        if (!ticket || Date.now() - issuedAt >= 55_000) {
            return null;
        }
        return SessionHandoff.createHandoffPayload({ticket});
    }

    /**
     * True when the current page URL carries a pop-out handoff id (not yet consumed).
     * @returns {boolean}
     */
    hasPendingHandoff() {
        return !!SessionHandoff.peekHandoffIdFromLocation();
    }

    /** @returns {{username: string, token: string}|null} */
    getSavedLogin() {
        return SvgWebSocket.savedLogin();
    }

    /** @returns {boolean} WebSocket open (may still be waiting for Minecraft). */
    isConnected() {
        return !!this.webSocketController?.isConnected();
    }

    /** @returns {boolean} Fully joined after capability handshake. */
    isJoined() {
        return !!this.webSocketController?.isJoined?.();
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

    /** @returns {Promise<{microphones: MediaDeviceInfo[], speakers: MediaDeviceInfo[], available: boolean, reason: string}>} */
    getAudioDevices() {
        return this.audioController.getAudioDevices();
    }

    stopMic() {
        this.audioController?.stopMic();
    }

    // --- Skin / gamepad helpers (instance methods; not static classes) ---

    mcHeadsUrl(identifier, kind, size) {
        return SkinUrl.mcHeadsUrl(identifier, kind, size);
    }

    resolveSkinIdentifier(name, uuid) {
        return SkinUrl.resolveSkinIdentifier(name, uuid);
    }

    getConnectedGamepad() {
        return Gamepad.getConnectedGamepad();
    }

    getGamepadFamily(id) {
        return Gamepad.detectGamepadFamily(id);
    }

    #onConnectStatus(status) {
        if (status?.waitingForMinecraft) {
            this.#joined = false;
            this.#lastConnecting = {
                username: this.#lastConnecting?.username,
                waitingForMinecraft: true,
                joinTimeoutSeconds: status.joinTimeoutSeconds
            };
            this.#emitHost(Event.CLIENT_CONNECTING, this.#lastConnecting);
            return;
        }
        if (status?.connected) {
            this.#joined = true;
            this.#sessionLive = true;
            this.#emitHost(Event.CLIENT_CONNECTED, {
                username: status.username,
                uuid: status.uuid ?? null,
                waitingForMinecraft: false
            });
            void this.voice.startPreferredMic();
            return;
        }
        this.#emitDisconnected(status);
    }

    #wireBuiltinEvents() {
        if (this.#wired || !this.webSocketController) {
            return;
        }
        this.#wired = true;

        this.webSocketController.addEventListener("statusChange", (status) => {
            if (status?.reason === "left the game"
                || status?.code === 4003
                || status?.code === 1000
                || status?.code === 1001) {
                this.#emitHost(Event.LEAVE_VC, {
                    disconnectType: classifyDisconnect(status?.code, status?.reason)
                });
            }
        }, true);

        this.webSocketController.addEventListener("message", (data) => {
            this.#emitHost(Event.MESSAGE, data);
        }, true);
        this.webSocketController.addEventListener("voicePlayers", (data) => {
            this.#emitHost(Event.VOICE_PLAYERS, data);
        }, true);
        this.webSocketController.addEventListener("selfSkin", (skin) => {
            this.#emitHost(Event.SELF_SKIN, skin);
        }, true);
        this.audioController.onMicActivity = (speaking) => this.#emitHost(Event.LOCAL_SPEAKING_CHANGE, speaking);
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

/** Prototype map so custom UIs can read names before constructing. */
SvgClient.prototype.Event = Event;

if (typeof globalThis !== "undefined") {
    const replay = globalThis.__SVG_JS_EXECUTED__ === true;
    globalThis.__SVG_JS_EXECUTED__ = true;
    if (!replay) {
        globalThis.SvgClient = SvgClient;
    }

    // Custom UIs that load svg.js directly (no default-page boot) still get svgMap().
    if (!replay && typeof globalThis.svgMap !== "function") {
        globalThis.svgMap = function svgMap() {
            try {
                localStorage.setItem("debug", "true");
            } catch {
                // ignore
            }
            const base = (typeof document !== "undefined" && document.currentScript?.src)
                || globalThis.location?.href;
            if (!base || typeof fetch !== "function") {
                return Promise.resolve(false);
            }
            const mapUrl = new URL("svg.js.map", base).href;
            const jsUrl = new URL("svg.js", base).href;
            return fetch(mapUrl, {cache: "no-store"}).then((res) => {
                if (!res.ok) {
                    throw new Error("svg.js.map HTTP " + res.status);
                }
                return res.text();
            }).then(() => {
                if (typeof location !== "undefined" && typeof location.reload === "function") {
                    location.reload();
                }
                return true;
            });
        };
    }
}
