/**
 * Audio / transmit control surface for {@link SvgClient} ({@code client.voice}).
 */

import {SvgAudio} from "./audio/audio.js";
import * as ReceiveVolumes from "./audio/receive-volumes.js";

const TRANSMIT_MODE_KEY = "svgTransmitMode";
const VAD_SLIDER_KEY = "svgVadSensitivity";
const GAIN_DB_KEY = "svgMicGainDb";
const GAIN_SLIDER_KEY_LEGACY = "svgMicGainPercent";
const GAIN_AUTO_KEY = "svgMicGainAuto";
const PREFERRED_MIC_KEY = "preferredMic";
const PREFERRED_SPEAKER_KEY = "preferredSpeaker";
const GAIN_MAX_DB = 24;

/** @typedef {"ptt"|"voice"} TransmitMode */

/**
 * @param {number} slider 1…100
 * @param {number} defaultStart
 * @returns {{start: number, stop: number}}
 */
export function sensitivityToThresholds(slider, defaultStart = SvgAudio.DEFAULT_VAD_START) {
    const clamped = Math.max(1, Math.min(100, Number(slider) || 50));
    const t = (clamped - 1) / 99;
    const mult = 0.3 * Math.pow(10, t);
    const start = defaultStart * mult;
    const stop = start * 0.5;
    return {start, stop};
}

/**
 * @returns {number} 0…24 dB
 */
function loadSavedGainDb() {
    try {
        const rawDb = Number(localStorage.getItem(GAIN_DB_KEY));
        if (Number.isFinite(rawDb)) {
            return Math.max(0, Math.min(GAIN_MAX_DB, Math.round(rawDb)));
        }
        const legacyPct = Number(localStorage.getItem(GAIN_SLIDER_KEY_LEGACY));
        if (Number.isFinite(legacyPct) && legacyPct > 0) {
            const db = Math.round(20 * Math.log10(Math.max(0.01, legacyPct / 100)));
            return Math.max(0, Math.min(GAIN_MAX_DB, db));
        }
    } catch {
        // ignore
    }
    return 0;
}

export class VoiceController {
    /** Transmit mode: push-to-talk. */
    static PTT = "ptt";
    /** Transmit mode: voice activity detection. */
    static VAD = "voice";

    /**
     * @param {{
     *   getAudio: () => import("./audio/audio.js").SvgAudio|null,
     *   isJoined: () => boolean,
     *   emit: (name: string, payload?: *) => void,
     *   log: (message: string, extra?: *) => void,
     *   vadEnergyEvent: string,
     *   audioStateEvent: string,
     *   transmitModeEvent: string,
     *   deafenStateEvent: string
     * }} deps
     */
    constructor(deps) {
        this.#getAudio = deps.getAudio;
        this.#isJoined = deps.isJoined;
        this.#emit = deps.emit;
        this.#log = deps.log;
        this.#vadEnergyEvent = deps.vadEnergyEvent;
        this.#audioStateEvent = deps.audioStateEvent;
        this.#transmitModeEvent = deps.transmitModeEvent;
        this.#deafenStateEvent = deps.deafenStateEvent;

        /** @type {TransmitMode} */
        this.#transmitMode = VoiceController.VAD;
        this.#pttActive = false;
        this.#gainAuto = false;
        this.#gainDb = 0;
        this.#vadSensitivity = 50;
        this.#wiredEnergy = false;
        this.#preferredMic = "";
        this.#preferredSpeaker = "";
        this.#lastAudioOn = null;
    }

    #getAudio;
    #isJoined;
    #emit;
    #log;
    #vadEnergyEvent;
    #audioStateEvent;
    #transmitModeEvent;
    #deafenStateEvent;
    #transmitMode;
    #pttActive;
    #gainAuto;
    #gainDb;
    #vadSensitivity;
    #wiredEnergy;
    #preferredMic;
    #preferredSpeaker;
    #lastAudioOn;

    /** @returns {typeof VoiceController.PTT} */
    get PTT() {
        return VoiceController.PTT;
    }

    /** @returns {typeof VoiceController.VAD} */
    get VAD() {
        return VoiceController.VAD;
    }

    /**
     * Apply persisted transmit / VAD / gain / device prefs and wire audio providers.
     */
    loadFromStorage() {
        try {
            const mode = localStorage.getItem(TRANSMIT_MODE_KEY);
            this.#transmitMode = mode === VoiceController.PTT
                ? VoiceController.PTT
                : VoiceController.VAD;
        } catch {
            this.#transmitMode = VoiceController.VAD;
        }

        try {
            const raw = Number(localStorage.getItem(VAD_SLIDER_KEY));
            this.#vadSensitivity = Number.isFinite(raw)
                ? Math.max(1, Math.min(100, raw))
                : 50;
        } catch {
            this.#vadSensitivity = 50;
        }

        try {
            this.#gainAuto = localStorage.getItem(GAIN_AUTO_KEY) === "1";
        } catch {
            this.#gainAuto = false;
        }
        this.#gainDb = loadSavedGainDb();

        try {
            this.#preferredMic = localStorage.getItem(PREFERRED_MIC_KEY) || "";
        } catch {
            this.#preferredMic = "";
        }
        try {
            this.#preferredSpeaker = localStorage.getItem(PREFERRED_SPEAKER_KEY) || "";
        } catch {
            this.#preferredSpeaker = "";
        }

        this.#applyTransmitProviders();
        this.#applyVad();
        this.#applyGain();
        this.#wireEnergy();
        this.#emitMode();
        this.#emitAudioState(true);
    }

    /** Wire mic transmit providers (safe to call after audio init). */
    attachAudio() {
        this.#applyTransmitProviders();
        this.#applyVad();
        this.#applyGain();
        this.#wireEnergy();
    }

    #applyTransmitProviders() {
        const audio = this.#getAudio();
        if (!audio) {
            return;
        }
        audio.setTransmitModeProvider(() => this.#transmitMode);
        audio.setPttActiveProvider(() => this.#pttActive);
    }

    #wireEnergy() {
        if (this.#wiredEnergy) {
            return;
        }
        const audio = this.#getAudio();
        if (!audio) {
            return;
        }
        this.#wiredEnergy = true;
        audio.setEnergyCallback((energy) => {
            this.#emit(this.#vadEnergyEvent, energy);
        });
    }

    #applyVad() {
        const {start, stop} = sensitivityToThresholds(this.#vadSensitivity);
        this.#getAudio()?.setVadThreshold(start, stop);
    }

    #applyGain() {
        const db = this.#gainAuto ? 0 : this.#gainDb;
        this.#getAudio()?.setInputGainDb(db);
    }

    #persistTransmitMode() {
        try {
            localStorage.setItem(TRANSMIT_MODE_KEY, this.#transmitMode);
        } catch {
            // ignore
        }
    }

    #persistVad() {
        try {
            localStorage.setItem(VAD_SLIDER_KEY, String(this.#vadSensitivity));
        } catch {
            // ignore
        }
    }

    #persistGain() {
        try {
            localStorage.setItem(GAIN_DB_KEY, String(this.#gainDb));
            localStorage.setItem(GAIN_AUTO_KEY, this.#gainAuto ? "1" : "0");
        } catch {
            // ignore
        }
    }

    #persistDevice(key, value) {
        try {
            if (value) {
                localStorage.setItem(key, value);
            } else {
                localStorage.removeItem(key);
            }
        } catch {
            // ignore
        }
    }

    /** @returns {boolean} */
    #computeAudioOn() {
        if (this.#transmitMode === VoiceController.PTT) {
            return this.#pttActive;
        }
        return !this.#getAudio()?.muted;
    }

    /**
     * @param {boolean} [force]
     */
    #emitAudioState(force = false) {
        const on = this.#computeAudioOn();
        if (!force && this.#lastAudioOn === on) {
            return;
        }
        this.#lastAudioOn = on;
        this.#emit(this.#audioStateEvent, on);
    }

    #emitMode() {
        this.#emit(this.#transmitModeEvent, this.#transmitMode);
    }

    #emitDeafenState() {
        this.#emit(this.#deafenStateEvent, this.isDeafened());
    }

    /**
     * @param {TransmitMode|string} mode {@link VoiceController.PTT} or {@link VoiceController.VAD}
     */
    setTransmitMode(mode) {
        const next = mode === VoiceController.PTT
            ? VoiceController.PTT
            : VoiceController.VAD;
        if (next === this.#transmitMode) {
            this.#emitMode();
            return;
        }
        this.#transmitMode = next;
        this.#persistTransmitMode();
        if (this.#transmitMode !== VoiceController.PTT) {
            this.#pttActive = false;
        }
        this.#applyTransmitProviders();
        this.#emitMode();
        this.#emitAudioState();
    }

    /** @returns {TransmitMode} */
    getTransmitMode() {
        return this.#transmitMode;
    }

    /**
     * Turn transmit audio on.
     * PTT: hold. VAD: hold is ignored (use {@link toggleAudio}).
     */
    audioOn() {
        if (this.#transmitMode !== VoiceController.PTT) {
            return;
        }
        this.#pttActive = true;
        this.#emitAudioState();
    }

    /**
     * Turn transmit audio off.
     * PTT: release. VAD: release is ignored (use {@link toggleAudio}).
     */
    audioOff() {
        if (this.#transmitMode === VoiceController.PTT) {
            this.#pttActive = false;
            this.#emitAudioState();
            return;
        }
        this.#pttActive = false;
    }

    /**
     * Mute-button click. Applies in VAD; ignored in PTT.
     * @returns {boolean} {@code true} if audio is now on
     */
    toggleAudio() {
        if (this.#transmitMode === VoiceController.PTT) {
            return this.#computeAudioOn();
        }
        const audio = this.#getAudio();
        if (!audio) {
            return true;
        }
        audio.toggleMute();
        this.#emitAudioState();
        return this.#computeAudioOn();
    }

    /** @returns {boolean} */
    isAudioOn() {
        return this.#computeAudioOn();
    }

    /**
     * Numeric mic gain in dB (0…24). Disables auto gain.
     * @param {number} db
     */
    setGain(db) {
        this.#gainAuto = false;
        this.#gainDb = Math.max(0, Math.min(GAIN_MAX_DB, Math.round(Number(db) || 0)));
        this.#persistGain();
        this.#applyGain();
    }

    /** Enable automatic mic gain (0 dB). */
    setGainAuto() {
        this.#gainAuto = true;
        this.#persistGain();
        this.#applyGain();
    }

    /** @returns {boolean} */
    isGainAuto() {
        return this.#gainAuto;
    }

    /** @returns {number} */
    getGainDb() {
        return this.#gainDb;
    }

    /**
     * @param {number} sensitivity 1…100 (1 = most sensitive)
     */
    setVadSensitivity(sensitivity) {
        this.#vadSensitivity = Math.max(1, Math.min(100, Math.round(Number(sensitivity) || 50)));
        this.#persistVad();
        this.#applyVad();
    }

    /** @returns {number} */
    getVadSensitivity() {
        return this.#vadSensitivity;
    }

    /**
     * Current VAD start threshold (for UI meter marker).
     * @returns {number}
     */
    getVadStartThreshold() {
        return sensitivityToThresholds(this.#vadSensitivity).start;
    }

    /** @returns {string} */
    getPreferredMic() {
        return this.#preferredMic;
    }

    /** @returns {string} */
    getPreferredSpeaker() {
        return this.#preferredSpeaker;
    }

    /**
     * Select the microphone. Persists the choice and switches if already joined.
     * @param {string} deviceId
     * @returns {Promise<{ok: boolean, reason?: string}>}
     */
    async setMic(deviceId) {
        const id = String(deviceId || "");
        this.#preferredMic = id;
        this.#persistDevice(PREFERRED_MIC_KEY, id);
        if (!this.#isJoined()) {
            return {ok: true, reason: "saved"};
        }
        return this.#switchOrStartMic(id);
    }

    /**
     * Start the preferred (or default) microphone after join.
     * @returns {Promise<{ok: boolean, reason?: string}>}
     */
    async startPreferredMic() {
        return this.#switchOrStartMic(this.#preferredMic);
    }

    /**
     * @param {string} [deviceId]
     * @returns {Promise<{ok: boolean, reason?: string}>}
     */
    async #switchOrStartMic(deviceId) {
        const audio = this.#getAudio();
        if (!audio) {
            return {ok: false, reason: "audio_unavailable"};
        }
        const runtime = audio.getAudioRuntime?.();
        if (!runtime?.canCaptureMic) {
            this.#log("[Audio] Mic capture unsupported in this browser/context. Joined in compatibility mode.");
            return {ok: false, reason: "unsupported"};
        }
        try {
            if (audio.micNode) {
                await audio.switchMic(deviceId || undefined);
            } else {
                await audio.startMic(deviceId || undefined);
            }
            return {ok: true};
        } catch (error) {
            this.#log("Failed to start microphone. Receive/chat still available.", error);
            return {ok: false, reason: error?.message || "start_failed"};
        }
    }

    /**
     * Select the speaker / output device. Persists the choice.
     * @param {string} deviceId
     * @returns {Promise<{ok: boolean, reason?: string}>}
     */
    async setSpeaker(deviceId) {
        const id = String(deviceId || "");
        this.#preferredSpeaker = id;
        this.#persistDevice(PREFERRED_SPEAKER_KEY, id);
        const audio = this.#getAudio();
        if (!audio || !id) {
            return {ok: true, reason: id ? "saved" : "empty"};
        }
        try {
            const ok = await audio.setOutputDevice(id);
            return ok ? {ok: true} : {ok: false, reason: "set_failed"};
        } catch (error) {
            this.#log("Failed to set speaker.", error);
            return {ok: false, reason: error?.message || "set_failed"};
        }
    }

    /** Apply the stored speaker once audio is ready. */
    async applyPreferredSpeaker() {
        if (!this.#preferredSpeaker) {
            return {ok: true, reason: "none"};
        }
        return this.setSpeaker(this.#preferredSpeaker);
    }

    // --- Receive volumes (prefs live in receive-volumes module) ---

    getPrefs() {
        return ReceiveVolumes.getPrefs();
    }

    setMaster(percent, options) {
        return ReceiveVolumes.setMaster(percent, options);
    }

    isDeafened() {
        return ReceiveVolumes.isDeafened();
    }

    toggleDeafen() {
        const deafened = ReceiveVolumes.toggleDeafen();
        this.#emitDeafenState();
        return deafened;
    }

    setOther(percent, muted, opts) {
        return ReceiveVolumes.setOther(percent, muted, opts);
    }

    setPlayer(uuid, percent, muted, opts) {
        return ReceiveVolumes.setPlayer(uuid, percent, muted, opts);
    }

    getPlayerPercent(uuid) {
        return ReceiveVolumes.getPlayerPercent(uuid);
    }

    getVolumeRows() {
        return ReceiveVolumes.getVolumeRows();
    }

    isSpeaking(uuid) {
        return ReceiveVolumes.isSpeaking(uuid);
    }
}
