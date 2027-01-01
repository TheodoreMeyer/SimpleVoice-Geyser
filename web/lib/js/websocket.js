import {
    decodeOpusFrame,
    getAudioCapabilities,
    getAudioDecompileStats,
    warmupAudioDecompiler
} from "./audio/AudioByteDecompiler.js";
import {applyUserGain, clearVoicePlayers, noteHeard, setRoster} from "./audio/receive-volumes.js";
import {Logger} from "./utils/logger.js";
import {BUILD_ID, PROJECT_VERSION} from "./build-info.js";
import {
    isBackendTransferStatus,
    isMicFrameFresh,
    isSupportedOpusChunk,
    MIC_OPUS_ENCODER_CONFIG
} from "./audio/mic-format.mjs";

/**
 * Map a websocket close (and optional reason) to a UI-facing disconnect type.
 * Does not expose policy sets to callers.
 *
 * @param {number} [code]
 * @param {string} [reason]
 * @returns {"outdated"|"fatal"|"server_shutdown"|"timeout"|"no_reconnect"|"normal"}
 */
export function classifyDisconnect(code, reason = "") {
    const r = String(reason || "");
    if (code === SvgWebSocket.DisconnectPolicy.OUTDATED || r === "update_required") {
        return "outdated";
    }
    if (SvgWebSocket.DisconnectPolicy.FATAL.has(code) || r === "fatal" || r === "auth_rejected") {
        return "fatal";
    }
    if (code === SvgWebSocket.DisconnectPolicy.SERVER_SHUTDOWN) {
        return "server_shutdown";
    }
    if (code === SvgWebSocket.DisconnectPolicy.TIMEOUT || r === "join_wait_expired") {
        return "timeout";
    }
    if (SvgWebSocket.DisconnectPolicy.NO_RECONNECT.has(code)) {
        return "no_reconnect";
    }
    return "normal";
}

export class SvgWebSocket {

    static MAX_RECONNECT_ATTEMPTS = 5;
    static MAX_MIC_FRAME_AGE_MS = 150;
    static MAX_OPUS_BUFFERED_BYTES = 640;
    static DisconnectPolicy = {
        FATAL: new Set([4003, 4004, 4005]),
        NO_RECONNECT: new Set([4001, 4004, 4005, 4006]),
        TIMEOUT: 4002,
        SERVER_SHUTDOWN: 4006,
        OUTDATED: 4008
    };
    #eventListeners = {
        statusChange: [],
        message: [],
        voicePlayers: [],
        selfSkin: [],
        groups: []
    };

    /**
     *
     * @param {SvgAudio}audioController
     */
    constructor(audioController) {
        this.audioController = audioController;
        this.ws = null;
        this.reconnectTimeout = null;
        this.lastCredentials = null;
        this.lastTicket = null;
        this.lastTicketIssuedAt = 0;
        /** @type {"password"|"token"|"both"} server auth mode from /web/config (not UI branding). */
        this.authType = "password";
        this.connectAttempt = 0;
        this.micEncoder = null;
        this.micEncoderGeneration = 0;
        this.micPendingCaptureTimes = [];
        this._rxBinaryQueue = [];
        this._rxBinaryProcessing = false;
        /** @type {string|URL|Location|null} */
        this.pageLocation = null;
        this.#resetState();
    }

    /**
     * Page URL used for relative {@code /auth} and {@code /ws}.
     * @returns {URL}
     */
    #pageUrl() {
        try {
            const loc = this.pageLocation;
            const href = loc
                ? String(loc.href || loc)
                : (typeof window !== "undefined" ? window.location.href : "http://localhost/");
            const base = typeof window !== "undefined" ? window.location.href : "http://localhost/";
            return new URL(href, base);
        } catch {
            return new URL("http://localhost/");
        }
    }

    /**
     * @param {"password"|"token"|"both"|string} authType
     */
    setAuthType(authType) {
        this.authType = ["token", "both"].includes(authType) ? authType : "password";
    }

    initWebSocket() {
        void warmupAudioDecompiler();

        this.audioController.onMicData((frame) => this.#sendMicFrame(frame));
    }

    static #SAVED_LOGIN_KEY = "svg.savedLogin";

    static savedLogin() {
        try {
            const saved = JSON.parse(localStorage.getItem(SvgWebSocket.#SAVED_LOGIN_KEY));
            return saved?.token ? saved : null;
        } catch {
            return null;
        }
    }

    static #forgetLogin() {
        try {
            localStorage.removeItem(SvgWebSocket.#SAVED_LOGIN_KEY);
        } catch {
            // storage unavailable
        }
    }

    #loginSecret() {
        const {password} = this.lastCredentials;
        const authType = this.authType;
        if (authType === "password") {
            return {secret: {password}, usedSaved: false};
        }
        if (password) {
            return {secret: authType === "both" ? {password, code: password} : {code: password}, usedSaved: false};
        }
        const saved = SvgWebSocket.savedLogin();
        return saved ? {secret: {token: saved.token}, usedSaved: true} : {secret: {}, usedSaved: false};
    }

    connect(username, password, onStatusChange, pageLocation) {
        this.lastCredentials = { username, password };
        this.lastTicket = null;
        this.lastTicketIssuedAt = 0;
        if (pageLocation) {
            this.pageLocation = pageLocation;
        }
        this.#resetState();
        this.addEventListener("statusChange", onStatusChange);
        this.#createSocket();
    }

    connectWithTicket(username, ticket, onStatusChange, pageLocation) {
        this.lastCredentials = {username, password: ""};
        this.lastTicket = null;
        this.lastTicketIssuedAt = 0;
        if (pageLocation) {
            this.pageLocation = pageLocation;
        }
        this.#resetState();
        this.addEventListener("statusChange", onStatusChange);
        this.#createSocket(ticket);
    }

    addEventListener(type, listener, persistsAfterConnection = false) {
        if (!Object.hasOwn(this.#eventListeners, type)) {
            Logger.log(`Cannot add event listener for event "${type}" because it does not exist.`)
            return;
        }
        this.#eventListeners[type].push({
            func: listener,
            isPersistent: persistsAfterConnection
        });
    }
    #runEventListeners(type, ...args) {
        this.#eventListeners[type].forEach(listener => listener.func(...args));
    }
    #removeTemporaryEventListeners() {
        for (const type in this.#eventListeners) {
            this.#eventListeners[type] = this.#eventListeners[type].filter(listener => listener.isPersistent);
        }
    }

    #resetState() {
        this.#resetMicNegotiation();
        this._rxBinaryQueue = [];
        this._rxBinaryProcessing = false;
        this.reconnectAttempts = 0;
        this.manualClose = false;
        this.hasJoined = false;
        this.waitingForMinecraft = false;
        this.joinTimeoutSeconds = 60;
        this.fatalAuthError = false;
        this.lastDisconnectDetail = "";
        this.rxBinaryFrames = 0;
        this.rxBinaryBytes = 0;
        this.rxStereoFrames = 0;
        this.rxMonoFrames = 0;
        this.rxMalformedFrames = 0;
        this.rxOpusFrames = 0;
        this.capabilityProbeFailures = 0;
        this.reOpen = true;

        this.#removeTemporaryEventListeners();
    }

    async #createSocket(handoffTicket = null) {
        this.#resetMicNegotiation();
        this.hasJoined = false;
        const attempt = ++this.connectAttempt;
        if (this.ws) {
            try {
                // Keep handler refs so obsolete-socket probes in tests/runtime can still fire;
                // handlers no-op via this.ws !== socket guards after we swap this.ws.
                if (this.ws.readyState === WebSocket.OPEN || this.ws.readyState === WebSocket.CONNECTING) {
                    this.ws.close();
                }
            } catch {
                // ignore
            }
            this.ws = null;
        }

        const pageUrl = this.#pageUrl();
        const protocol = pageUrl.protocol === "https:" ? "wss:" : "ws:";
        if (!pageUrl.pathname.endsWith("/")) {
            const lastSegment = pageUrl.pathname.substring(pageUrl.pathname.lastIndexOf("/") + 1);
            const looksLikeFile = lastSegment.includes(".");
            pageUrl.pathname = looksLikeFile
                ? pageUrl.pathname.substring(0, pageUrl.pathname.lastIndexOf("/") + 1)
                : `${pageUrl.pathname}/`;
        }

        const wsUrl = new URL("ws", pageUrl);
        wsUrl.protocol = protocol;

        const ticket = handoffTicket || await this.#login(new URL("auth", pageUrl).href);
        if (attempt !== this.connectAttempt || ticket === null) return;

        // The ticket rides in the subprotocol list because browsers cannot set headers on a WebSocket.
        const socket = new WebSocket(wsUrl.href, ["svg", ticket]);
        this.ws = socket;
        this.ws.binaryType = "arraybuffer";
        this.fatalAuthError = false;

        this.ws.onopen = () => {
            if (this.ws !== socket) return;
            Logger.log("WebSocket open; joining...");
            this.reconnectAttempts = 0;
            // UI "connected" waits for CLIENT_CONNECTED (pending Minecraft join possible).
        };

        this.ws.onmessage = async (event) => {
            if (this.ws !== socket || socket.readyState !== WebSocket.OPEN) return;
            if (typeof event.data === "string") {
                try {
                    const data = JSON.parse(event.data);
                    const packetType = String(data.type || "").toLowerCase();
                    const msg = String(data.message || "").toLowerCase();

                    if (data?.fatal === true) {
                        this.fatalAuthError = true;
                        this.stopReconnection();
                    }

                    const waitingForMinecraft = data.waitingForMinecraft === true
                        || (packetType === "status" && (
                            msg.includes("waiting for you to join minecraft")
                            || msg.includes("waiting for you to finish joining")
                            || msg.includes("waiting for voice chat")
                        ));
                    if (waitingForMinecraft) {
                        // Keep the socket open; server is holding a pending join until MC/SVC ready.
                        this.waitingForMinecraft = true;
                        if (Number.isFinite(data.joinTimeoutSeconds)) {
                            this.joinTimeoutSeconds = Math.max(1, Math.floor(Number(data.joinTimeoutSeconds)));
                        }
                        Logger.log(msg.includes("voice chat")
                            ? "Waiting for voice chat..."
                            : "Waiting for Minecraft join...");
                        this.#runEventListeners("statusChange", {
                            connected: false,
                            waitingForMinecraft: true,
                            joinTimeoutSeconds: this.joinTimeoutSeconds
                        });
                    }

                    if (packetType === "status" && msg.includes("connected as")) {
                        this.hasJoined = true;
                        this.waitingForMinecraft = false;
                        try {
                            sessionStorage.removeItem("svgOutdatedReloadOnce");
                        } catch {
                            // ignore
                        }
                        await this.#sendCapabilitiesOnce();
                        if (this.ws !== socket || socket.readyState !== WebSocket.OPEN) return;
                        this.#runEventListeners("statusChange", {
                            connected: true,
                            waitingForMinecraft: false,
                            username: data.username || this.lastCredentials?.username,
                            uuid: data.uuid || null
                        });
                    }

                    if (packetType === "status" && isBackendTransferStatus(msg)) {
                        clearVoicePlayers();
                        this.#runEventListeners("selfSkin", null);
                        this.micFormatAcknowledged = false;
                        this.audioController.setMicTransmissionEnabled(false);
                        this.#destroyMicEncoder();
                    }

                    if (packetType === "capabilities_ack") {
                        await this.#applyMicFormatAck(socket);
                        if (this.ws !== socket || socket.readyState !== WebSocket.OPEN) return;
                    }

                    if (packetType === "voice_players") {
                        setRoster(data.players);
                        this.#runEventListeners("voicePlayers", data.players);
                        const skin = typeof data.selfSkin === "string" && /^[0-9a-f]{1,64}$/i.test(data.selfSkin)
                            ? data.selfSkin.toLowerCase() : null;
                        this.#runEventListeners("selfSkin", skin);
                    }

                    if (packetType === "groups") {
                        this.#runEventListeners("groups", {
                            groups: data.groups || [],
                            current: data.current ?? null,
                            members: data.members || [],
                            currentType: data.currentType ?? null,
                            currentHasPassword: !!data.currentHasPassword
                        });
                    }

                    if (packetType === "chat") {
                        const chatMsg = String(data.message || "");
                        const chatHtml = data.html != null ? String(data.html) : null;
                        if (chatMsg || chatHtml) {
                            Logger.log(chatMsg || "", chatHtml);
                        }
                    }

                    if (packetType === "error") {
                        this.lastDisconnectDetail = String(data.message || "");
                        const isFatalError = msg.includes("bedrock player to join") ||
                            msg.includes("use /svg pswd") ||
                            msg.includes("access denied:") ||
                            msg.includes("did not join the minecraft server in time") ||
                            msg.includes("left the game.");

                        if (isFatalError) {
                            this.fatalAuthError = true;
                            this.stopReconnection();

                            if (this.ws && this.ws.readyState === WebSocket.OPEN) {
                                this.ws.close();
                            }
                        }
                    }

                    if (msg.includes("left the game.")) {
                        this.stopReconnection();
                    }

                    Logger.debug((packetType || "info") + ": " + (data.message || JSON.stringify(data)));

                    this.#runEventListeners("message", {
                        type: "json",
                        fatalAuthError: this.fatalAuthError,
                        packetType: packetType,
                        msg: msg
                    })
                } catch {
                    Logger.log("Received non-JSON message: " + event.type);
                    Logger.debug("Server: " + event.data);

                    this.#runEventListeners("message", {
                        type: "text",
                        eventType: event.type,
                        eventData: event.data
                    })
                }
            } else {
                this.#enqueueBinaryFrame(event.data);
            }
        };

        this.ws.onclose = (event) => {
            if (this.ws && this.ws !== socket) return;
            clearVoicePlayers();
            this.#runEventListeners("selfSkin", null);
            const code = event.code;
            const reason = event.reason || "";

            Logger.log("Disconnected.");
            console.log("WebSocket closed:", code, reason);

            this.audioController.resetAudioState();
            this.micFormatAcknowledged = false;
            this.#destroyMicEncoder();
            this.waitingForMinecraft = false;
            this.#runEventListeners("statusChange", {
                connected: false,
                waitingForMinecraft: false,
                code: code,
                reason: reason
            });

            if (code === SvgWebSocket.DisconnectPolicy.OUTDATED || reason === "update_required") {
                this.stopReconnection();
                const reloadKey = "svgOutdatedReloadOnce";
                if (!sessionStorage.getItem(reloadKey)) {
                    sessionStorage.setItem(reloadKey, "1");
                    Logger.log("Outdated client. Cache-bust reload once...");
                    // Bust caches via a temporary query param; the page strips it
                    // from the address bar on load (see index.html / v2.js).
                    const url = this.#pageUrl();
                    url.searchParams.set("_svg", String(Date.now()));
                    location.replace(url.toString());
                    return;
                }
                sessionStorage.removeItem(reloadKey);
                Logger.log("Outdated client after reload — server web assets are stale.");
                return;
            }

            // Fatal disconnect: hard stop.
            if (SvgWebSocket.DisconnectPolicy.FATAL.has(code) || reason === "fatal") {
                this.fatalAuthError = true;
                this.stopReconnection();
                Logger.log("Fatal disconnect. Reconnect disabled.");
                return;
            }

            if (code === SvgWebSocket.DisconnectPolicy.SERVER_SHUTDOWN) {
                this.stopReconnection();
                Logger.log("Server shutdown: " + reason);
                return;
            }

            if (code === SvgWebSocket.DisconnectPolicy.TIMEOUT
                || reason === "join_wait_expired") {
                this.fatalAuthError = true;
                this.stopReconnection();
                Logger.log("Join wait expired / timeout disconnect.");
                return;
            }

            if (SvgWebSocket.DisconnectPolicy.NO_RECONNECT.has(code)) {
                this.stopReconnection();
                return;
            }

            this.#reconnectIfAllowed();
        };

        this.ws.onerror = () => {
            // Do not stop reconnection here — onclose decides reconnect policy.
            Logger.log("WebSocket error occurred.");
        };
    }

    #reconnectIfAllowed() {
        const shouldReconnect = !this.manualClose
            && this.lastCredentials
            && this.reOpen
            && !this.fatalAuthError
            && this.reconnectAttempts < SvgWebSocket.MAX_RECONNECT_ATTEMPTS;

        if (shouldReconnect) {
            this.reconnectAttempts++;
            this.reconnectTimeout = setTimeout(() => {
                Logger.log(`Reconnecting... (${this.reconnectAttempts}/${SvgWebSocket.MAX_RECONNECT_ATTEMPTS})`);
                this.#createSocket();
            }, 3000);
        } else if (!this.manualClose && !this.hasJoined) {
            Logger.log("Stopped reconnecting after repeated pre-join failures.");
        }
    }

    async #login(authUrl) {
        let data = null;
        const {secret, usedSaved} = this.#loginSecret();
        try {
            const res = await fetch(authUrl, {
                method: "POST",
                cache: "no-store",
                headers: {"Content-Type": "application/json"},
                body: JSON.stringify({
                    username: this.lastCredentials.username,
                    ...secret,
                    clientType: {
                        type: "Web",
                        serverVersion: PROJECT_VERSION,
                        serverBuild: BUILD_ID
                    }
                })
            });
            data = await res.json();
        } catch {
            Logger.log("Login request failed.");
        }

        if (data?.ok === true && typeof data.ticket === "string") {
            this.lastTicket = data.ticket;
            this.lastTicketIssuedAt = Date.now();
            if (!this.lastCredentials.username && typeof data.username === "string") {
                this.lastCredentials.username = data.username;
            }
            if (typeof data.token === "string") {
                // The code is spent; later reconnects use the saved token.
                this.lastCredentials.password = "";
                try {
                    localStorage.setItem(SvgWebSocket.#SAVED_LOGIN_KEY, JSON.stringify({
                        username: this.lastCredentials.username.trim(),
                        token: data.token
                    }));
                } catch {
                    Logger.log("Could not save the login in this browser.");
                }
            }
            return data.ticket;
        }

        if (data?.ok === false) {
            if (usedSaved) {
                SvgWebSocket.#forgetLogin();
            }
            this.fatalAuthError = true;
            this.stopReconnection();
            this.lastDisconnectDetail = String(data.message || "");
            this.#runEventListeners("statusChange", {
                connected: false,
                waitingForMinecraft: false,
                reason: "auth_rejected"
            });
            this.#runEventListeners("message", {
                type: "json",
                fatalAuthError: true,
                packetType: "error",
                msg: String(data.message || "").toLowerCase()
            });
        } else {
            this.#reconnectIfAllowed();
        }
        return null;
    }

    isConnected() {
        return !!(
            this.ws &&
            this.ws.readyState === WebSocket.OPEN
        );
    }

    /** True after full voice join (not during pending Minecraft wait). */
    isJoined() {
        return !!this.hasJoined;
    }

    /** True while proxy/backend is waiting for the player to appear in Minecraft. */
    isWaitingForMinecraft() {
        return !!this.waitingForMinecraft;
    }

    /** Join/Cancel button: leave only when joined or actively waiting. */
    shouldCancelJoinAction() {
        return this.isJoined() || this.isWaitingForMinecraft();
    }

    stopReconnection() {
        this.reOpen = false;
        if (this.reconnectTimeout) {
            clearTimeout(this.reconnectTimeout);
            this.reconnectTimeout = null;
        }
    }

    disconnect() {
        this.connectAttempt++;
        this.manualClose = true;
        this.lastCredentials = null;
        this.lastTicket = null;
        this.lastTicketIssuedAt = 0;
        this.hasJoined = false;
        this.fatalAuthError = false;
        this.reconnectAttempts = 0;

        if (this.reconnectTimeout) {
            clearTimeout(this.reconnectTimeout);
            this.reconnectTimeout = null;
        }

        if (this.ws) {
            this.ws.close();
            this.ws = null;
        }
        this.audioController.setMicTransmissionEnabled(false);
        this.#destroyMicEncoder();
        this.#runEventListeners("statusChange", {
            connected: false,
            waitingForMinecraft: false,
            code: 1000,
            reason: ""
        });
    }

    sendChat(msg) {
        if (this.ws && this.ws.readyState === WebSocket.OPEN) {
            this.ws.send(JSON.stringify({ type: "chat", message: msg }));
        }
    }

    /**
     * @param {string} name
     * @param {string} [password]
     */
    joinGroup(name, password) {
        if (!this.ws || this.ws.readyState !== WebSocket.OPEN) {
            return;
        }
        const payload = { type: "join_group", name: String(name || "") };
        if (password) {
            payload.password = String(password);
        }
        this.ws.send(JSON.stringify(payload));
    }

    leaveGroup() {
        if (this.ws && this.ws.readyState === WebSocket.OPEN) {
            this.ws.send(JSON.stringify({ type: "leave_group" }));
        }
    }

    /**
     * @param {string} name
     * @param {string} [password]
     * @param {string} [groupType] isolated | normal | open (default isolated)
     */
    createGroup(name, password, groupType) {
        if (!this.ws || this.ws.readyState !== WebSocket.OPEN) {
            return;
        }
        const payload = {
            type: "create_group",
            name: String(name || "").trim(),
            groupType: String(groupType || "isolated").trim().toLowerCase() || "isolated"
        };
        if (password) {
            payload.password = String(password);
        }
        this.ws.send(JSON.stringify(payload));
    }

    async #sendCapabilitiesOnce() {
        if (!this.ws || this.ws.readyState !== WebSocket.OPEN || this.capabilitiesSent) {
            return;
        }
        this.capabilitiesSent = true;
        const socket = this.ws;
        let audio = {
            supportsOpusDecoder: false,
            supportsSenderUuid: false,
            secureContext: !!window.isSecureContext,
            decoder: {opusWasm: false, webCodecs: false},
            opusMic: false
        };

        try {
            const caps = await getAudioCapabilities();
            if (this.ws !== socket || socket.readyState !== WebSocket.OPEN) return;
            const runtime = this.audioController.getAudioRuntime();
            const canDecodeOpus = caps.supportsOpusDecoder && runtime.workletSupported;
            const supportsMicOpus = await this.#configureMicEncoder(socket);
            if (this.ws !== socket || socket.readyState !== WebSocket.OPEN) return;
            audio = {
                supportsOpusDecoder: canDecodeOpus,
                supportsSenderUuid: true,
                secureContext: caps.secureContext,
                decoder: caps.decoder,
                opusMic: supportsMicOpus
            };

            Logger.log(
                `[AudioRX] Client capabilities sent: ` +
                `opusMic=${supportsMicOpus} opusDecoder=${canDecodeOpus} secure=${caps.secureContext}`
            );
        } catch (err) {
            if (this.ws !== socket || socket.readyState !== WebSocket.OPEN) return;
            this.capabilityProbeFailures++;
            this.#destroyMicEncoder();
            Logger.log(`[AudioRX] Capability probe failed: ${err?.message || err}`);
        }

        if (this.ws !== socket || socket.readyState !== WebSocket.OPEN) return;
        this.lastCapabilities = {
            type: "capabilities",
            serverVersion: PROJECT_VERSION,
            serverBuild: BUILD_ID,
            audio
        };
        socket.send(JSON.stringify(this.lastCapabilities));
    }

    async #configureMicEncoder(socket) {
        if (this.audioController.getAudioRuntime().sampleRate !== 48000
            || typeof AudioEncoder === "undefined"
            || typeof AudioData === "undefined") {
            return false;
        }

        const config = MIC_OPUS_ENCODER_CONFIG;
        try {
            const support = await AudioEncoder.isConfigSupported(config);
            if (this.ws !== socket || socket.readyState !== WebSocket.OPEN) return false;
            if (!support.supported || this.audioController.getAudioRuntime().sampleRate !== 48000) return false;
            this.#destroyMicEncoder();
            const generation = this.micEncoderGeneration;
            const captureTimes = this.micPendingCaptureTimes = [];
            this.micEncoder = new AudioEncoder({
                output: (chunk) => {
                    if (generation !== this.micEncoderGeneration
                        || !this.micFormatAcknowledged) return;
                    if (!isSupportedOpusChunk(chunk)) {
                        this.#disableMic(new Error("Opus encoder returned an unsupported packet"));
                        return;
                    }
                    // Chromium's Opus clock omits skipped input; retain the original capture clock.
                    const captureTimestamp = captureTimes.shift();
                    if (captureTimestamp === undefined) {
                        this.#disableMic(new Error("Opus encoder returned an unmatched packet"));
                        return;
                    }
                    if (!this.ws || this.ws.readyState !== WebSocket.OPEN
                        || this.ws.bufferedAmount > SvgWebSocket.MAX_OPUS_BUFFERED_BYTES
                        || !isMicFrameFresh(
                            captureTimestamp,
                            this.audioController.getAudioContextTimeUs(),
                            SvgWebSocket.MAX_MIC_FRAME_AGE_MS
                        )) return;
                    const packet = new Uint8Array(chunk.byteLength);
                    chunk.copyTo(packet);
                    this.ws.send(packet);
                },
                error: (error) => {
                    if (generation === this.micEncoderGeneration) this.#disableMic(error);
                }
            });
            this.micEncoder.configure(support.config || config);
            return true;
        } catch (error) {
            if (this.ws !== socket || socket.readyState !== WebSocket.OPEN) return false;
            this.#destroyMicEncoder();
            Logger.log(`[AudioTX] Opus encoding unavailable: ${error?.message || error}`);
            return false;
        }
    }

    async #applyMicFormatAck(socket) {
        this.audioController.setMicTransmissionEnabled(false);
        this.micFormatAcknowledged = false;
        if (!this.micEncoder) {
            const supported = await this.#configureMicEncoder(socket);
            if (this.ws !== socket || socket.readyState !== WebSocket.OPEN) return;
            if (!supported) {
                this.#disableMic(new Error("Opus encoder could not be initialized"));
                return;
            }
        }
        this.micFormatAcknowledged = true;
        this.audioController.setMicTransmissionEnabled(true);
        Logger.log("[AudioTX] Opus microphone enabled");
    }

    #resetMicNegotiation() {
        this.#destroyMicEncoder();
        this.capabilitiesSent = false;
        this.lastCapabilities = null;
        this.micFormatAcknowledged = false;
        this.audioController.setMicTransmissionEnabled(false);
    }

    #sendMicFrame({samples, timestamp}) {
        if (!this.micFormatAcknowledged || !this.ws || this.ws.readyState !== WebSocket.OPEN
            || !isMicFrameFresh(
                timestamp,
                this.audioController.getAudioContextTimeUs(),
                SvgWebSocket.MAX_MIC_FRAME_AGE_MS
            )) return;

        if (!this.micEncoder || this.micEncoder.encodeQueueSize >= 2
            || this.micPendingCaptureTimes.length >= 2
            || this.ws.bufferedAmount > SvgWebSocket.MAX_OPUS_BUFFERED_BYTES) return;
        const data = new AudioData({
            format: "f32-planar",
            sampleRate: 48000,
            numberOfFrames: 960,
            numberOfChannels: 1,
            timestamp,
            data: samples
        });
        try {
            this.micPendingCaptureTimes.push(timestamp);
            this.micEncoder.encode(data);
        } catch (error) {
            this.#disableMic(error);
        } finally {
            data.close();
        }
    }

    #destroyMicEncoder() {
        this.micEncoderGeneration++;
        this.micPendingCaptureTimes.length = 0;
        if (this.micEncoder && this.micEncoder.state !== "closed") {
            try {
                this.micEncoder.close();
            } catch {
            }
        }
        this.micEncoder = null;
    }

    #disableMic(error) {
        this.micFormatAcknowledged = false;
        this.audioController.setMicTransmissionEnabled(false);
        this.#destroyMicEncoder();
        Logger.log(`[AudioTX] Opus microphone unavailable: ${error?.message || error}`);
    }

    /**
     * Serialize binary RX so Opus decode/play never overlaps across frames.
     * @param {ArrayBuffer} arrayBuffer
     */
    #enqueueBinaryFrame(arrayBuffer) {
        this._rxBinaryQueue.push(arrayBuffer);
        if (this._rxBinaryProcessing) {
            return;
        }
        this._rxBinaryProcessing = true;
        void this.#drainBinaryQueue();
    }

    async #drainBinaryQueue() {
        try {
            while (this._rxBinaryQueue.length > 0) {
                const frame = this._rxBinaryQueue.shift();
                await this.#handleIncomingBinaryFrame(frame);
            }
        } finally {
            this._rxBinaryProcessing = false;
            if (this._rxBinaryQueue.length > 0) {
                this._rxBinaryProcessing = true;
                void this.#drainBinaryQueue();
            }
        }
    }

    async #handleIncomingBinaryFrame(arrayBuffer) {
        this.rxBinaryFrames++;
        this.rxBinaryBytes += arrayBuffer.byteLength || 0;

        const frameResult = await decodeOpusFrame(arrayBuffer);
        if (frameResult) {
            if (frameResult.malformed) {
                this.rxMalformedFrames++;
                Logger.debug(`[AudioRX] Opus frame ignored: ${frameResult.reason || "malformed"}`);
                return;
            }

            this.rxOpusFrames++;
            const packet = frameResult.packet;
            const senderUuid = frameResult.meta?.senderUuid || null;
            if (senderUuid) {
                noteHeard(senderUuid);
            }
            packet.senderId = senderUuid || packet.senderId || "other";
            if (packet?.samples) {
                applyUserGain(packet.samples, senderUuid);
            }
            if (packet.channels === 2) {
                this.rxStereoFrames++;
            } else {
                this.rxMonoFrames++;
            }
            this.audioController.playAudio(packet);
            this.#maybeLogAudioStats();
            return;
        }

        this.rxMalformedFrames++;
    }

    #maybeLogAudioStats() {
        if (this.rxBinaryFrames % 100 !== 0) {
            return;
        }
        const decompile = getAudioDecompileStats();
        Logger.debug(
            `[AudioRX] frames=${this.rxBinaryFrames} bytes=${this.rxBinaryBytes} ` +
            `opus=${this.rxOpusFrames} ` +
            `stereo=${this.rxStereoFrames} mono=${this.rxMonoFrames} malformed=${this.rxMalformedFrames} ` +
            `decodeErrors=${decompile.decodeErrors} capabilityProbeFailures=${this.capabilityProbeFailures}`
        );
    }

}
