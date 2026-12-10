import {SvgWebSocket} from "./websocket.js";
import {SvgAudio} from "./audio/audio.js";
import {ChatLogger} from "./utils/logger.js";
import {CallableEvent, Event} from "./events.js";
import {onSpeakingChange, onVolumesChange} from "./audio/receive-volumes.js";

/**
 * @import {SvgClientOptions} from "./utils/types.js"
 */

export {Event, CallableEvent};

/**
 * UI-independent SVG protocol client (audio + websocket).
 * Default UI lives under {@code web/def/} and hooks in via {@link #registerEvent}.
 *
 * @example
 * const client = new SvgClient({ chat: {...} });
 * client.registerEvent(Event.LEAVE_VC, () => { ... });
 * await client.start();
 * client.callEvent(CallableEvent.ON_JOIN, { username });
 */
export class SvgClient {

    /**
     * @param {SvgClientOptions} options
     */
    constructor(options = {}) {
        this.audioController = null;
        this.audioRuntime = null;
        this.options = options;
        this.webSocketController = null;
        this.chatLogger = null;
        /** @type {Map<string, Set<Function>>} */
        this.#hostListeners = new Map();
        this.#wired = false;
    }

    #hostListeners;
    #wired;

    /**
     * Initializes audio + websocket only. Mount your own UI afterwards.
     *
     * @returns {Promise<void>}
     */
    async start() {
        this.audioController = new SvgAudio();
        this.webSocketController = new SvgWebSocket(this.audioController);

        this.chatLogger =
            new ChatLogger(
                this.options.chat,
                this.webSocketController
            );

        this.chatLogger.init();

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
     * Subscribe to a client/protocol event.
     *
     * @param {string} eventName {@link Event} value or raw websocket bus name
     * @param {Function} handler
     * @param {boolean} [persistsAfterConnection=true]
     */
    registerEvent(eventName, handler, persistsAfterConnection = true) {
        if (typeof handler !== "function") {
            return;
        }
        if (!this.#hostListeners.has(eventName)) {
            this.#hostListeners.set(eventName, new Set());
        }
        this.#hostListeners.get(eventName).add(handler);

        if (!this.webSocketController) {
            return;
        }
        this.#attachToTransport(eventName, handler, persistsAfterConnection);
    }

    /**
     * Emit a callable host event (and notify registerEvent listeners).
     *
     * @param {string} eventName {@link CallableEvent} value
     * @param {*} [payload]
     */
    callEvent(eventName, payload) {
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

    #wireBuiltinEvents() {
        if (this.#wired || !this.webSocketController) {
            return;
        }
        this.#wired = true;

        this.webSocketController.addEventListener("statusChange", (status) => {
            this.#emitHost(Event.STATUS_CHANGE, status);
            // shortcut: map common leave/close codes; expand when custom UIs need finer leave reasons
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

        // Attach any listeners registered before start().
        for (const [eventName, handlers] of this.#hostListeners) {
            for (const handler of handlers) {
                this.#attachToTransport(eventName, handler, true);
            }
        }
    }

    #attachToTransport(eventName, handler, persistsAfterConnection) {
        const wsEvents = new Set([
            Event.STATUS_CHANGE,
            Event.MESSAGE,
            Event.VOICE_PLAYERS,
            Event.GROUPS,
            "statusChange",
            "message",
            "voicePlayers",
            "groups"
        ]);
        if (wsEvents.has(eventName) && this.webSocketController) {
            const busName = eventName === Event.STATUS_CHANGE ? "statusChange"
                : eventName === Event.MESSAGE ? "message"
                    : eventName === Event.VOICE_PLAYERS ? "voicePlayers"
                        : eventName === Event.GROUPS ? "groups"
                            : eventName;
            this.webSocketController.addEventListener(busName, handler, persistsAfterConnection);
        }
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
