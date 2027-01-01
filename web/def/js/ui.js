import {Event as SvgEvent} from "./svg-api.js";
import {appendUiChat} from "./utils/chat-logger.js";
import {SvgLang} from "./utils/lang.js";
import {bindPasswordReveal} from "./utils/password-reveal.js";
import {PttController} from "./ptt.js";
import {AdjustVolumesUI} from "./volumes.js";
import {GroupsUI} from "./groups.js";
import {SpeakersUI} from "./speakers.js";
import {ScreenRouter} from "./screens.js";
import {hidePlayerIdentity, showPlayerIdentity} from "./player-identity.js";
import {setPopoutHandoffProvider} from "./theme.js";

/**
 * @import {SvgUIOptions, PttElements} from "./utils/internal-types.js"
 */

/** Soft clip warning threshold shown under the gain slider (matches SVC). */
const GAIN_WARN_DB = 10;
const GAIN_MAX_DB = 24;
/** Energy display reference (RMS²-ish scale via sqrt). */
const ENERGY_DISPLAY_REF = 0.0005;

export class SvgUI {

    /** @type {import("./utils/types.js").FormElements} */
    form;
    /** @type {import("./utils/types.js").AudioElements} */
    audio;

    /** @type {import("./utils/types.js").PttElements} */
    ptt;

    /** @type {import("./utils/types.js").ScreenElements} */
    screens;


    /**
     * @param {SvgUIOptions} options
     */
    constructor(options = {}) {
        this.client = options.client;

        this.form = options.form;
        this.audio = options.audio;
        this.ptt = options.ptt;
        this.screens = options.screens;

        this.pttController = null;
        this.screenRouter = null;
        this._lastVadStart = this.client.voice.getVadStartThreshold();
        /** Smoothed energy for the VAD meter (EMA). */
        this._smoothedVadEnergy = 0;
        this._audioOn = true;
        this._pttChrome = false;
        this._micIndicator = null;
        /** Chrome flags from CLIENT_* — not session queries. */
        this._joined = false;
        this._waitingForMinecraft = false;
        this._pendingJoinCountdownTimer = null;
        this.speakersUI = new SpeakersUI(this.client);
        this.groupSpeakersUI = new SpeakersUI(this.client, "svcGroupSpeakers", "svcGroupSpeakersList");
    }

    setSelectUnavailable(select, label) {
        select.innerHTML = "";

        const option = document.createElement("option");
        option.disabled = true;
        option.selected = true;
        SvgLang.setElement(option, label);

        select.appendChild(option);
        select.disabled = true;
    }

    async populateAudioDevices() {
        const { micSelect, speakerSelect } = this.audio;

        const {
            microphones,
            speakers,
            available,
            reason
        } = await this.client.getAudioDevices();

        micSelect.innerHTML = "";
        speakerSelect.innerHTML = "";

        if (!available) {
            const fallbackReason =
                reason || SvgLang.string("audioFallbackDefaultReason");

            this.setSelectUnavailable(
                micSelect,
                "microphoneUnavailableLabel"
            );

            this.setSelectUnavailable(
                speakerSelect,
                "speakerUnavailableLabel"
            );

            appendUiChat(`[Audio] ${fallbackReason}`);
            return;
        }

        for (const mic of microphones) {
            const option = document.createElement("option");

            option.value = mic.deviceId;
            const micIndex = micSelect.options.length + 1;
            SvgLang.setElement(option,
                () => mic.label ||
                    `${SvgLang.string("microphoneIndexPrefix")} ${micIndex}`
            );

            micSelect.appendChild(option);
        }

        for (const speaker of speakers) {
            const option = document.createElement("option");

            option.value = speaker.deviceId;
            const speakerIndex = speakerSelect.options.length + 1;
            SvgLang.setElement(option,
                () => speaker.label ||
                    `${SvgLang.string("speakerIndexPrefix")} ${speakerIndex}`
            );

            speakerSelect.appendChild(option);
        }

        if (microphones.length === 0) {
            this.setSelectUnavailable(
                micSelect,
                "noMicrophoneDetectedLabel"
            );
        } else {
            micSelect.disabled = false;
        }

        if (speakers.length === 0) {
            this.setSelectUnavailable(
                speakerSelect,
                "noSpeakerDetectedLabel"
            );
        } else {
            speakerSelect.disabled = false;
        }

        const savedMic = this.client.voice.getPreferredMic();
        const savedSpeaker = this.client.voice.getPreferredSpeaker();

        if (savedMic &&
            microphones.some(d => d.deviceId === savedMic)
        ) {
            micSelect.value = savedMic;
        }

        if (savedSpeaker &&
            speakers.some(d => d.deviceId === savedSpeaker)
        ) {
            speakerSelect.value = savedSpeaker;
            await this.client.voice.setSpeaker(savedSpeaker);
        } else if (speakerSelect.value) {
            await this.client.voice.setSpeaker(speakerSelect.value);
        }

        if (micSelect.value) {
            await this.client.voice.setMic(micSelect.value);
        }

        this.#renderDeviceLists();
        this.#syncJoinDeviceButtons();
    }

    #renderDeviceLists() {
        const { micSelect, speakerSelect, micList, speakerList } = this.audio;
        if (micList) {
            this.#fillDeviceList(micList, micSelect, "mic");
        }
        if (speakerList) {
            this.#fillDeviceList(speakerList, speakerSelect, "speaker");
        }
        this.#syncJoinDeviceButtons();
    }

    /** Mirror selected device names onto the join-form picker buttons. */
    #syncJoinDeviceButtons() {
        const { micSelect, speakerSelect } = this.audio;
        const joinMic = this.screens?.joinOpenMic;
        const joinSpeaker = this.screens?.joinOpenSpeaker;
        if (joinMic && micSelect) {
            const opt = micSelect.selectedOptions[0];
            const label = opt && !opt.disabled
                ? (opt.textContent || opt.value)
                : (SvgLang.string("micLoad") || "Loading Microphones...");
            joinMic.textContent = label;
            joinMic.title = label;
        }
        if (joinSpeaker && speakerSelect) {
            const opt = speakerSelect.selectedOptions[0];
            const label = opt && !opt.disabled
                ? (opt.textContent || opt.value)
                : (SvgLang.string("speakLoad") || "Loading Speakers...");
            joinSpeaker.textContent = label;
            joinSpeaker.title = label;
        }
    }

    /**
     * @param {HTMLElement} listEl
     * @param {HTMLSelectElement} select
     * @param {"mic"|"speaker"} kind
     */
    #fillDeviceList(listEl, select, kind) {
        listEl.replaceChildren();
        const iconSrc = kind === "mic" ? "images/v2/mic.png" : "images/v2/docs.png";

        for (const option of select.options) {
            if (option.disabled && !option.value) {
                continue;
            }
            if (!option.value) {
                continue;
            }

            const row = document.createElement("button");
            row.type = "button";
            row.className = "svcListRow";
            if (option.value === select.value) {
                row.classList.add("selected");
            }

            const iconWrap = document.createElement("span");
            iconWrap.className = "svcListIcon";
            const img = document.createElement("img");
            img.src = iconSrc;
            img.alt = "";
            img.width = 28;
            img.height = 28;
            img.className = "svcIconImg";
            const check = document.createElement("span");
            check.className = "svcListCheck";
            iconWrap.appendChild(img);
            iconWrap.appendChild(check);

            const label = document.createElement("span");
            label.className = "svcListLabel mcTextStyle2";
            label.textContent = option.textContent || option.value;

            row.appendChild(iconWrap);
            row.appendChild(label);
            row.addEventListener("click", () => {
                select.value = option.value;
                select.dispatchEvent(new Event("change", { bubbles: true }));
                this.#renderDeviceLists();
                this.screenRouter?.back();
            });
            listEl.appendChild(row);
        }

        if (listEl.childElementCount === 0) {
            const empty = document.createElement("div");
            empty.className = "svcListRow";
            empty.textContent = SvgLang.string(
                kind === "mic" ? "noMicrophoneDetectedLabel" : "noSpeakerDetectedLabel"
            ) || "—";
            listEl.appendChild(empty);
        }
    }

    #stopPendingJoinCountdown() {
        if (this._pendingJoinCountdownTimer !== null) {
            clearInterval(this._pendingJoinCountdownTimer);
            this._pendingJoinCountdownTimer = null;
        }
        document.body.classList.remove("pending-minecraft-join");
    }

    #startPendingJoinCountdown(joinTimeoutSeconds) {
        this.#stopPendingJoinCountdown();
        document.body.classList.add("pending-minecraft-join");
        const pendingJoinSecondsEl = document.getElementById("pendingJoinSeconds");
        let remaining = Number.isFinite(joinTimeoutSeconds)
            ? Math.max(1, Math.floor(joinTimeoutSeconds))
            : (SvgLang.webBranding.joinTimeoutSeconds || 60);
        if (pendingJoinSecondsEl) {
            pendingJoinSecondsEl.textContent = String(remaining);
        }
        this._pendingJoinCountdownTimer = setInterval(() => {
            remaining -= 1;
            if (pendingJoinSecondsEl) {
                pendingJoinSecondsEl.textContent = String(Math.max(0, remaining));
            }
            if (remaining <= 0) {
                this.#stopPendingJoinCountdown();
            }
        }, 1000);
    }

    #leaveVoice() {
        // Cancel pending wait or leave a full session. Handshake-only connect is not cancelable.
        if (!this._joined && !this._waitingForMinecraft) {
            return;
        }
        // disconnect() stops the mic; UI cleanup listens to CLIENT_DISCONNECTED.
        this.client.disconnect();
    }

    #onClientDisconnectUi() {
        this._joined = false;
        this._waitingForMinecraft = false;
        this.#stopPendingJoinCountdown();
        this.pttController?.reset();
        this.screenRouter?.reset();
        this.groupsUI?.reset();
        document.body.classList.remove("pending-minecraft-join");
        hidePlayerIdentity();
        SvgLang.setElement(this.form.joinButton, "joinBtnUnconnectedLabel");
        const statusEl = this.form.statusEl;
        if (statusEl) {
            SvgLang.setElement(statusEl, "statusDisconnectedLabel");
            statusEl.classList.remove("connected");
            statusEl.classList.add("disconnected");
        }
        if (this.audio?.micSelect) {
            this.audio.micSelect.disabled = false;
        }
        if (this.audio?.speakerSelect) {
            this.audio.speakerSelect.disabled = false;
        }
    }

    async init() {
        const {
            formEl,
            joinButton,
            statusEl,
            usernameInput,
            passwordInput
        } = this.form;

        bindPasswordReveal(
            passwordInput,
            document.querySelector('[data-svg="ui.password-reveal-login"]')
        );

        const {
            speakerSelect,
            micSelect,
            muteBtn,
            muteSpeakerBtn,
            micIndicator,
            vadEnergyBar,
            vadMarker,
            vadSlider,
            gainSlider,
            gainValueLabel,
            gainModeBtn,
            gainWarnEl,
            volumesRoot,
            volumesSearch,
            volumesList
        } = this.audio;

        const {
            micCard,
            transmitModeSelect,
            activationMethodBtn,
            pttCard,
            pttBindingControls,
            bindPttBtn,
            clearPttBtn,
            pttBindingLabel,
            pttControls,
            pushToTalkBtn,
            fullscreenPttBtn,
            pttFullscreenOverlay,
            pushToTalkFullscreenBtn,
            exitFullscreenPttBtn,
            allowBackgroundPttCheckbox
        } = this.ptt;

        this.screenRouter = new ScreenRouter(this.screens.root);
        this.screenRouter.bind({
            openSettings: this.screens.openSettings,
            openGroups: this.screens.openGroups,
            openCreateGroup: this.screens.openCreateGroup,
            hubVolumesIcon: this.screens.hubVolumesIcon,
            openMic: this.screens.openMic,
            openSpeaker: this.screens.openSpeaker,
            joinOpenMic: this.screens.joinOpenMic,
            joinOpenSpeaker: this.screens.joinOpenSpeaker
        });

        this._micIndicator = micIndicator;
        this.client.registerEvent(SvgEvent.AUDIO_STATE_CHANGED, (on) => {
            this._audioOn = !!on;
            this.#syncMicIndicator();
            this.#syncMuteButton(muteBtn);
            this.pttController?.setMuted(!on && !this._pttChrome);
        }, true);
        this.client.registerEvent(SvgEvent.TRANSMIT_MODE_CHANGED, (mode) => {
            this._pttChrome = mode === this.client.voice.PTT;
            this.#syncMicIndicator();
        }, true);
        this.#initMicSettingsControls({
            vadEnergyBar,
            vadMarker,
            vadSlider,
            gainSlider,
            gainValueLabel,
            gainModeBtn,
            gainWarnEl,
            masterSlider: this.audio.masterSlider,
            masterValueLabel: this.audio.masterValueLabel
        });

        this.adjustVolumesUI = new AdjustVolumesUI({
            client: this.client,
            root: volumesRoot,
            listEl: volumesList,
            searchInput: volumesSearch
        });
        this.adjustVolumesUI.init();

        this.groupsUI = new GroupsUI({
            listEl: this.screens.groupsList,
            openCurrentBtn: this.screens.groupsOpenCurrent,
            passwordInput: this.screens.groupsPassword,
            joinSubmitBtn: this.screens.groupsJoinSubmit,
            leaveBtn: this.screens.groupsLeave,
            menuTitleEl: this.screens.groupMenuTitle,
            menuMembersEl: this.screens.groupMenuMembers,
            createNameInput: this.screens.createGroupName,
            createPasswordInput: this.screens.createGroupPassword,
            createTypeSelect: this.screens.createGroupType,
            createTypeHintEl: this.screens.createGroupTypeHint,
            createSubmitBtn: this.screens.createGroupSubmit,
            client: this.client,
            joinGroup: (name, password) => this.client.joinGroup(name, password),
            leaveGroup: () => this.client.leaveGroup(),
            createGroup: (name, password, type) => this.client.createGroup(name, password, type),
            openGroupMenu: () => {
                const cur = this.screenRouter?.current();
                if (cur === "create-group" || cur === "group-password") {
                    this.screenRouter.show("group-menu", { push: false });
                } else {
                    this.screenRouter?.show("group-menu");
                }
            },
            openGroupsList: () => {
                this.screenRouter?.show("groups", { push: false });
            },
            openPasswordScreen: () => this.screenRouter?.show("group-password")
        });
        this.groupsUI.init();
        this.client.registerEvent(
            SvgEvent.GROUPS,
            (data) => this.groupsUI.update(data),
            true
        );

        try {
            await this.populateAudioDevices();
            appendUiChat("Audio devices loaded successfully.");
        } catch (error) {
            console.error(error);
            appendUiChat("Failed to load audio devices.");
        }

        if (navigator.mediaDevices &&
            typeof navigator.mediaDevices.addEventListener === "function"
        ) {

            navigator.mediaDevices.addEventListener(
                "devicechange",
                async () => {

                    try {
                        await this.populateAudioDevices();

                        appendUiChat("Audio device list refreshed.");
                    } catch (error) {
                        console.error(error);

                        appendUiChat("Failed to refresh audio devices.");
                    }
                }
            );
        }

        this.pttController =
            new PttController( /** @type {PttElements} */{
                client: this.client,
                micCard: micCard,
                transmitModeSelect: transmitModeSelect,
                activationMethodBtn: activationMethodBtn,
                pttCard: pttCard,
                pttBindingControls: pttBindingControls,
                bindPttBtn: bindPttBtn,
                clearPttBtn: clearPttBtn,
                pttBindingLabel: pttBindingLabel,
                pttControls: pttControls,
                pushToTalkBtn: pushToTalkBtn,
                fullscreenPttBtn: fullscreenPttBtn,
                pttFullscreenOverlay: pttFullscreenOverlay,
                pushToTalkFullscreenBtn: pushToTalkFullscreenBtn,
                exitFullscreenPttBtn: exitFullscreenPttBtn,
                allowBackgroundPttCheckbox: allowBackgroundPttCheckbox
            });

        this.pttController.init();

        this.client.registerEvent(SvgEvent.CLIENT_CONNECTING, (status) => {
            if (!status?.waitingForMinecraft) {
                return;
            }
            this._joined = false;
            this._waitingForMinecraft = true;
            this.#startPendingJoinCountdown(status.joinTimeoutSeconds);
            document.body.classList.remove("connected");
            SvgLang.setElement(statusEl, "joinWaitMinecraft");
            statusEl.classList.remove("connected");
            statusEl.classList.add("disconnected");
            SvgLang.setElement(joinButton, "joinBtnCancelWaitLabel");
        }, true);

        this.client.registerEvent(SvgEvent.CLIENT_CONNECTED, (status) => {
            this._joined = true;
            this._waitingForMinecraft = false;
            this.#stopPendingJoinCountdown();
            this.screenRouter?.reset();

            statusEl.classList.remove("disconnected");
            statusEl.classList.add("connected");
            showPlayerIdentity(
                status.username || usernameInput.value || "",
                status.uuid
            );
            SvgLang.setElement(joinButton, "joinBtnConnectedLabel");
        }, true);

        this.client.registerEvent(SvgEvent.CLIENT_DISCONNECTED, () => {
            this.#onClientDisconnectUi();
        }, true);

        formEl.addEventListener("submit", async e => {
                e.preventDefault();

                // Only cancel when fully joined or actively waiting — an open WS alone
                // (handshake in flight) must not swallow the first Join click.
                if (this._joined || this._waitingForMinecraft) {
                    this.#leaveVoice();
                    return;
                }

                await this.client.connect({
                    username: usernameInput.value,
                    password: passwordInput.value
                }, window.location);
            }
        );

        muteBtn.addEventListener("click",
            () => {
                this.client.voice.toggleAudio();
            }
        );

        if (muteSpeakerBtn) {
            const syncDeafenUi = (deafened) => {
                muteSpeakerBtn.classList.toggle("muted", deafened);
                muteSpeakerBtn.classList.toggle("unmuted", !deafened);
                muteSpeakerBtn.setAttribute(
                    "aria-label",
                    deafened
                        ? (SvgLang.string("muteSpeakerUnmuteLabel") || "Unmute speaker")
                        : (SvgLang.string("muteSpeakerMuteLabel") || "Mute speaker")
                );
            };
            this.client.registerEvent(SvgEvent.DEAFEN_STATE_CHANGED, (deafened) => {
                syncDeafenUi(!!deafened);
            }, true);
            muteSpeakerBtn.addEventListener("click", () => {
                this.client.voice.toggleDeafen();
            });
        }

        speakerSelect.addEventListener("change",
            async () => {
                const result = await this.client.voice.setSpeaker(speakerSelect.value);
                if (!result?.ok) {
                    appendUiChat("Failed to set speaker.");
                }
                this.#renderDeviceLists();
            }
        );

        micSelect.addEventListener("change",
            async () => {
                const result = await this.client.voice.setMic(micSelect.value);
                if (!result?.ok && result?.reason !== "saved") {
                    appendUiChat("Failed to switch microphone. The previous microphone remains active.");
                }
                this.#renderDeviceLists();
            }
        );

        // Pop-out: library owns ticket handoff.
        setPopoutHandoffProvider(() => this.client.preparePopoutHandoff());

        // Pop-out child: lib reports a pending handoff; connect() consumes the ticket.
        if (this.client.hasPendingHandoff()) {
            passwordInput.value = "";
            formEl.dispatchEvent(new Event("submit", {bubbles: true, cancelable: true}));
        }
    }

    /**
     * @param {HTMLButtonElement} muteBtn
     */
    #syncMuteButton(muteBtn) {
        if (!muteBtn) {
            return;
        }
        const muted = !this._audioOn && !this._pttChrome;
        muteBtn.classList.toggle("muted", muted);
        muteBtn.classList.toggle("unmuted", !muted);
        muteBtn.setAttribute(
            "aria-label",
            muted
                ? (SvgLang.string("muteBtnUnmuteLabel") || "Unmute")
                : (SvgLang.string("muteBtnMuteLabel") || "Mute")
        );
    }

    #syncMicIndicator() {
        if (!this._micIndicator) {
            return;
        }
        if (this._pttChrome) {
            this._micIndicator.classList.toggle("active", this._audioOn);
            return;
        }
        const over = this._smoothedVadEnergy >= this._lastVadStart;
        this._micIndicator.classList.toggle("active", this._audioOn && over);
    }

    /**
     * Wire sensitivity / mic-gain (dB) / master receive sliders and the energy meter.
     * @param {{
     *   vadEnergyBar: HTMLElement,
     *   vadMarker: HTMLElement,
     *   vadSlider: HTMLInputElement,
     *   gainSlider: HTMLInputElement,
     *   gainValueLabel: HTMLElement,
     *   gainModeBtn?: HTMLButtonElement|null,
     *   gainWarnEl?: HTMLElement|null,
     *   masterSlider?: HTMLInputElement,
     *   masterValueLabel?: HTMLElement
     * }} els
     */
    #initMicSettingsControls(els) {
        const {
            vadEnergyBar,
            vadMarker,
            vadSlider,
            gainSlider,
            gainValueLabel,
            gainModeBtn,
            gainWarnEl,
            masterSlider,
            masterValueLabel
        } = els;

        const voice = this.client.voice;
        vadSlider.value = String(voice.getVadSensitivity());

        gainSlider.min = "0";
        gainSlider.max = String(GAIN_MAX_DB);
        gainSlider.step = "1";
        gainSlider.value = String(voice.getGainDb());

        const applySensitivity = () => {
            voice.setVadSensitivity(Number(vadSlider.value));
            this._lastVadStart = voice.getVadStartThreshold();
            this.#updateVadMarker(vadMarker, this._lastVadStart);
        };

        const syncGainUi = () => {
            const gainAuto = voice.isGainAuto();
            if (!gainAuto) {
                voice.setGain(Number(gainSlider.value) || 0);
                gainSlider.value = String(voice.getGainDb());
            }
            const db = gainAuto ? 0 : voice.getGainDb();
            const prefix = SvgLang.string("micGainLabel") || "Microphone Gain";
            gainValueLabel.textContent = `${prefix}: ${db} dB`;
            gainSlider.disabled = gainAuto;
            gainSlider.setAttribute("aria-disabled", gainAuto ? "true" : "false");
            gainSlider.closest(".mcOptionSlider")?.classList.toggle("is-disabled", gainAuto);
            if (gainModeBtn) {
                const modeLabel = gainAuto
                    ? (SvgLang.string("micGainAuto") || "Gain: Auto")
                    : (SvgLang.string("micGainManual") || "Gain: Manual");
                gainModeBtn.textContent = modeLabel;
                gainModeBtn.setAttribute("aria-pressed", gainAuto ? "true" : "false");
                gainModeBtn.classList.toggle("is-auto", gainAuto);
            }
            if (gainWarnEl) {
                const showWarn = !gainAuto && db > GAIN_WARN_DB;
                gainWarnEl.classList.toggle("dev-hidden", !showWarn);
            }
        };

        const applyMaster = () => {
            if (!masterSlider || !masterValueLabel) {
                return;
            }
            const percent = Number(masterSlider.value) || 100;
            const rounded = Math.max(0, Math.min(400, Math.round(percent)));
            const prefix = SvgLang.string("voiceChatVolumeLabel") || "Voice Chat Volume";
            masterValueLabel.textContent = `${prefix}: ${rounded}%`;
            voice.setMaster(rounded, { notify: false });
        };

        if (masterSlider) {
            masterSlider.max = "400";
            masterSlider.value = String(voice.getPrefs().master ?? 100);
            masterSlider.addEventListener("input", applyMaster);
            applyMaster();
        }

        vadSlider.addEventListener("input", applySensitivity);
        gainSlider.addEventListener("input", () => {
            if (voice.isGainAuto()) {
                return;
            }
            syncGainUi();
        });
        gainModeBtn?.addEventListener("click", () => {
            if (voice.isGainAuto()) {
                voice.setGain(Number(gainSlider.value) || voice.getGainDb());
            } else {
                voice.setGainAuto();
            }
            syncGainUi();
        });

        applySensitivity();
        syncGainUi();

        this.client.registerEvent(SvgEvent.On_VAD_ENERGY_CHANGE, (energy) => {
            this.#updateVadEnergyBar(vadEnergyBar, energy);
        }, true);
    }

    /**
     * @param {HTMLElement} marker
     * @param {number} startThreshold
     */
    #updateVadMarker(marker, startThreshold) {
        const pct = Math.min(
            100,
            (Math.sqrt(Math.max(0, startThreshold)) / Math.sqrt(ENERGY_DISPLAY_REF)) * 100
        );
        marker.style.left = `${pct}%`;
    }

    /**
     * @param {HTMLElement} bar
     * @param {number} energy
     */
    #updateVadEnergyBar(bar, energy) {
        const raw = Math.max(0, Number(energy) || 0);
        // Light EMA so the bar tracks quickly without flicker
        this._smoothedVadEnergy = this._smoothedVadEnergy * 0.55 + raw * 0.45;
        const pct = Math.min(
            100,
            (Math.sqrt(this._smoothedVadEnergy) / Math.sqrt(ENERGY_DISPLAY_REF)) * 100
        );
        bar.style.width = `${pct}%`;
        const over = this._smoothedVadEnergy >= this._lastVadStart;
        bar.style.background = over ? "#55c233" : "#8a8a8a";
        this.#syncMicIndicator();
    }
}
