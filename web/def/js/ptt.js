import {SvgLang} from "./utils/lang.js";
import {appendUiChat} from "./utils/chat-logger.js";
import {gamepadButtonLabel} from "./gamepad-labels.js";

/**
 * @import {PttElements} from "./utils/internal-types.js"
 */

const PTT_BINDING_KEY = "svgPttBinding";
const ALLOW_BACKGROUND_PTT_KEY = "svgAllowBackgroundPtt";

export class PttController {

    /**
     * @param {PttElements & {client?: import("./svg-api.js").SvgClient}} elements
     */
    constructor(elements) {
        this.elements = elements;
        this.client = elements.client;

        this.pttSources = new Set();

        this.bindingCaptureActive = false;
        this.muted = false;
        /** Chrome flag from {@code TRANSMIT_MODE_CHANGED} — not a lib mode query. */
        this.pttChrome = false;

        this.pttBinding = this.#loadPttBinding();
        this.allowBackgroundPtt = localStorage.getItem(ALLOW_BACKGROUND_PTT_KEY) === "true";
    }

    // ==================================================
    // Public API
    // ==================================================

    init() {
        this.client?.registerEvent(this.client.Event.TRANSMIT_MODE_CHANGED, (mode) => {
            this.pttChrome = mode === this.client.voice.PTT;
            this.elements.transmitModeSelect.value = this.pttChrome ? "ptt" : "voice";
            this.#updateTransmitModeUi();
        }, true);

        this.elements.transmitModeSelect.addEventListener("change", () => {
            this.#syncTransmitModeToLib();
        });

        if (this.elements.activationMethodBtn) {
            this.elements.activationMethodBtn.addEventListener("click", () => {
                const next = this.pttChrome ? this.client.voice.VAD : this.client.voice.PTT;
                this.client.voice.setTransmitMode(next);
            });
        }

        if (this.elements.allowBackgroundPttCheckbox) {
            this.elements.allowBackgroundPttCheckbox.checked = this.allowBackgroundPtt;

            this.elements.allowBackgroundPttCheckbox.addEventListener("change", () => {
                this.allowBackgroundPtt = this.elements.allowBackgroundPttCheckbox.checked;
                localStorage.setItem(ALLOW_BACKGROUND_PTT_KEY, this.allowBackgroundPtt ? "true" : "false");
                appendUiChat(`Background PTT ${this.allowBackgroundPtt ? "enabled" : "disabled"}.`);
            });
        }

        this.elements.bindPttBtn.addEventListener("click", () => {
            this.#setBindingCaptureState(true);
        });

        this.elements.clearPttBtn.addEventListener("click", () => {
            this.#savePttBinding(null);
            appendUiChat("Push-to-talk binding cleared.");
        });

        this.elements.fullscreenPttBtn.addEventListener("click", () => {
            this.#requestFullscreenPtt();
        });

        this.elements.exitFullscreenPttBtn.addEventListener("click", () => {
            this.#exitFullscreenPtt();
        });

        this.#registerHoldButton(this.elements.pushToTalkBtn, "button");
        this.#registerHoldButton(this.elements.pushToTalkFullscreenBtn, "fullscreen");

        window.addEventListener("keydown", (event) => {
            if (this.bindingCaptureActive) {
                event.preventDefault();

                if (event.code === "Escape") {
                    this.#setBindingCaptureState(false);
                    return;
                }

                this.#capturePttBinding({ type: "keyboard", code: event.code });
                return;
            }

            if (!this.pttChrome || !this.#bindingMatchesKeyboard(event) || event.repeat) return;
            if (this.#isEditableTarget(event.target)) return;

            event.preventDefault();
            this.#addPttSource(`keyboard:${this.pttBinding.code}`);
        });

        window.addEventListener("keyup", (event) => {
            if (!this.pttChrome || !this.#bindingMatchesKeyboard(event)) return;

            event.preventDefault();
            this.#removePttSource(`keyboard:${this.pttBinding.code}`);
        });

        window.addEventListener("mousedown", (event) => {
            if (this.bindingCaptureActive) {
                event.preventDefault();
                this.#capturePttBinding({ type: "mouse", button: event.button });
                return;
            }

            if (!this.pttChrome || !this.#bindingMatchesMouse(event)) return;

            event.preventDefault();
            this.#addPttSource(`mouse:${this.pttBinding.button}`);
        });

        window.addEventListener("mouseup", (event) => {
            if (!this.pttChrome || !this.#bindingMatchesMouse(event)) return;

            event.preventDefault();
            this.#removePttSource(`mouse:${this.pttBinding.button}`);
        });

        window.addEventListener("auxclick", (event) => {
            if ((this.bindingCaptureActive || (this.pttChrome && this.#bindingMatchesMouse(event))) && event.cancelable) {
                event.preventDefault();
            }
        });

        window.addEventListener("contextmenu", (event) => {
            if ((this.bindingCaptureActive || (this.pttChrome && this.#bindingMatchesMouse(event))) && event.cancelable) {
                event.preventDefault();
            }
        });

        window.addEventListener("blur", () => {
            if (this.allowBackgroundPtt) {
                return;
            }
            this.#clearPttSources();
        });

        document.addEventListener("visibilitychange", () => {
            if (document.hidden) {
                if (this.allowBackgroundPtt) {
                    return;
                }
                this.#clearPttSources();
                return;
            }

            if (this.allowBackgroundPtt) {
                // Keyboard/mouse release events are not guaranteed while unfocused.
                this.#clearKeyboardAndMouseSources();
            }
        });

        window.addEventListener("focus", () => {
            if (this.allowBackgroundPtt) {
                // Clear stale keyboard/mouse holds once focus is regained.
                this.#clearKeyboardAndMouseSources();
            }
        });

        document.addEventListener("fullscreenchange", () => {
            this.#setFullscreenPtt(document.fullscreenElement === this.elements.pttFullscreenOverlay);
        });

        window.addEventListener("gamepadconnected", (event) => {
            appendUiChat(`Controller connected: ${event.gamepad.id}`);
            this.#updatePttBindingLabel();
        });

        window.addEventListener("gamepaddisconnected", (event) => {
            appendUiChat(`Controller disconnected: ${event.gamepad.id}`);
            this.#updatePttBindingLabel();
        });

        this.#updatePttBindingLabel();
        this.#updateTransmitModeUi();
        this.#updatePttButtons();
        window.requestAnimationFrame(() => this.#pollGamepads());
    }

    isPttActive() {
        // Lib owns PTT gate; UI tracks sources and reports presses.
        return this.pttSources.size > 0;
    }

    setMuted(value) {
        this.muted = value;
        // In PTT mode mute is ignored by the lib; still clear UI holds when muted for chrome.
        if (this.muted && !this.pttChrome) {
            this.#clearPttSources();
        }
        this.#updatePttButtons();
    }

    reset() {
        this.#clearPttSources();
        this.#exitFullscreenPtt();
    }

    // ==================================================
    // Storage
    // ==================================================

    #loadPttBinding() {
        try {
            const raw = localStorage.getItem(PTT_BINDING_KEY);
            if (!raw) return null;

            const parsed = JSON.parse(raw);
            if (!parsed || typeof parsed !== "object") return null;

            if (parsed.type === "keyboard" && typeof parsed.code === "string") return parsed;
            if (parsed.type === "mouse" && Number.isInteger(parsed.button)) return parsed;
            if (parsed.type === "gamepad" && Number.isInteger(parsed.buttonIndex)) return parsed;
        } catch (error) {
            console.warn("Failed to load PTT binding:", error);
        }

        return null;
    }

    #savePttBinding(binding) {
        this.pttBinding = binding;

        if (binding) {
            localStorage.setItem(PTT_BINDING_KEY, JSON.stringify(binding));
        } else {
            localStorage.removeItem(PTT_BINDING_KEY);
        }

        this.#updatePttBindingLabel();
    }

    // ==================================================
    // State
    // ==================================================

    #syncTransmitModeToLib() {
        const voice = this.client?.voice;
        if (!voice) {
            return;
        }
        const mode = this.elements.transmitModeSelect.value === "ptt" ? voice.PTT : voice.VAD;
        voice.setTransmitMode(mode);
    }

    #syncPttToLib() {
        const voice = this.client?.voice;
        if (!voice) {
            return;
        }
        if (this.pttSources.size > 0) {
            voice.audioOn();
        } else {
            voice.audioOff();
        }
    }

    #addPttSource(sourceId) {
        this.pttSources.add(sourceId);
        this.#syncPttToLib();
        this.#updatePttButtons();
    }

    #removePttSource(sourceId) {
        this.pttSources.delete(sourceId);
        this.#syncPttToLib();
        this.#updatePttButtons();
    }

    #clearPttSources() {
        this.pttSources.clear();
        this.#syncPttToLib();
        this.#updatePttButtons();
    }

    #clearKeyboardAndMouseSources() {
        const retained = [];
        for (const sourceId of this.pttSources) {
            if (sourceId.startsWith("gamepad:")) {
                retained.push(sourceId);
            }
        }

        this.pttSources.clear();
        for (const sourceId of retained) {
            this.pttSources.add(sourceId);
        }

        this.#syncPttToLib();
        this.#updatePttButtons();
    }

    // ==================================================
    // UI
    // ==================================================

    #updatePttButtons() {
        const active = this.isPttActive();
        this.elements.pushToTalkBtn.classList.toggle("active", active);
        this.elements.pushToTalkFullscreenBtn.classList.toggle("active", active);
        SvgLang.setElement(this.elements.pushToTalkBtn, () => active
            ? SvgLang.string("pttTalkingLabel") : SvgLang.string("pushToTalkBtnText"));
        SvgLang.setElement(this.elements.pushToTalkFullscreenBtn, () => active
            ? SvgLang.string("pttTalkingLabel") : SvgLang.string("pushToTalkFullscreenBtnText"));
    }

    #updatePttBindingLabel() {
        SvgLang.setElement(this.elements.pttBindingLabel, () => this.bindingCaptureActive
            ? SvgLang.string("pttBindingWaiting") : this.#formatPttBinding(this.pttBinding));
    }

    #updateTransmitModeUi() {
        const pttMode = this.pttChrome;
        if (this.elements.pttCard) {
            this.elements.pttCard.classList.toggle("dev-hidden", !pttMode);
        }
        if (this.elements.micCard) {
            this.elements.micCard.classList.toggle("dev-hidden", pttMode);
        }

        if (this.elements.activationMethodBtn) {
            SvgLang.setElement(this.elements.activationMethodBtn, () => pttMode
                ? SvgLang.string("pushToTalkText")
                : SvgLang.string("voiceActivityText"));
        }

        this.elements.pttBindingControls.classList.toggle("dev-hidden", !pttMode);
        this.elements.pttControls.classList.toggle("dev-hidden", !pttMode);
        this.elements.fullscreenPttBtn.hidden = !pttMode;

        if (!pttMode) {
            this.#clearPttSources();
            this.#exitFullscreenPtt();
        }
    }

    #setBindingCaptureState(active) {
        this.bindingCaptureActive = active;
        SvgLang.setElement(this.elements.bindPttBtn, () => this.bindingCaptureActive
            ? SvgLang.string("pttBindingPrompt") : SvgLang.string("bindPttBtnText"));
        this.elements.bindPttBtn.disabled = active;
        this.elements.clearPttBtn.disabled = active;

        this.#updatePttBindingLabel();
    }

    // ==================================================
    // Formatting
    // ==================================================

    #formatMouseButton(button) {
        if (button === 0) return "Mouse Left Button";
        if (button === 1) return "Mouse Middle Button";
        if (button === 2) return "Mouse Right Button";
        if (button === 3) return "Mouse Back Button";
        if (button === 4) return "Mouse Forward Button";
        return `Mouse Button ${button}`;
    }

    #formatKeyboardCode(code) {
        const aliases = {
            Space: "Space",
            Escape: "Escape",
            ShiftLeft: "Left Shift",
            ShiftRight: "Right Shift",
            ControlLeft: "Left Ctrl",
            ControlRight: "Right Ctrl",
            AltLeft: "Left Alt",
            AltRight: "Right Alt",
            MetaLeft: "Left Meta",
            MetaRight: "Right Meta"
        };

        if (aliases[code]) return aliases[code];
        return code
            .replace(/^Key/, "")
            .replace(/^Digit/, "")
            .replace(/([a-z])([A-Z])/g, "$1 $2");
    }

    #formatPttBinding(binding) {
        if (!binding) {
            return SvgLang.string("pttBindingDescription");
        }

        if (binding.type === "keyboard") {
            return SvgLang.string("pttBoundTo").replace("{binding}", this.#formatKeyboardCode(binding.code));
        }

        if (binding.type === "mouse") {
            return SvgLang.string("pttBoundTo").replace("{binding}", this.#formatMouseButton(binding.button));
        }

        if (binding.type === "gamepad") {
            const connectedGamepad = this.client?.getConnectedGamepad?.();
            const family = this.client?.getGamepadFamily?.(
                connectedGamepad ? connectedGamepad.id : ""
            ) || "generic";
            const buttonName = gamepadButtonLabel(binding.buttonIndex, family);
            return SvgLang.string("pttBoundTo").replace("{binding}", `Controller ${buttonName}`);
        }

        return SvgLang.string("pttBindingDescription");
    }

    // ==================================================
    // Fullscreen
    // ==================================================

    #setFullscreenPtt(active) {
        document.body.classList.toggle("fullscreen-ptt-active", active);
        this.elements.pttFullscreenOverlay.classList.toggle("visible", active);
        this.elements.pttFullscreenOverlay.setAttribute("aria-hidden", active ? "false" : "true");
    }

    async #requestFullscreenPtt() {
        if (!this.pttChrome) return;

        this.#setFullscreenPtt(true);

        if (this.elements.pttFullscreenOverlay.requestFullscreen && document.fullscreenElement !== this.elements.pttFullscreenOverlay) {
            try {
                await this.elements.pttFullscreenOverlay.requestFullscreen();
            } catch (error) {
                console.warn("Fullscreen request failed:", error);
            }
        }
    }

    async #exitFullscreenPtt() {
        if (document.fullscreenElement === this.elements.pttFullscreenOverlay && document.exitFullscreen) {
            try {
                await document.exitFullscreen();
            } catch (error) {
                console.warn("Exiting fullscreen failed:", error);
            }
        }

        this.#setFullscreenPtt(false);
    }

    // ==================================================
    // Binding
    // ==================================================

    #capturePttBinding(binding) {
        this.#savePttBinding(binding);
        this.#setBindingCaptureState(false);
        appendUiChat(`Push-to-talk binding saved: ${this.#formatPttBinding(binding)}`);
    }

    #bindingMatchesKeyboard(event) {
        return this.pttBinding && this.pttBinding.type === "keyboard" && event.code === this.pttBinding.code;
    }

    #bindingMatchesMouse(event) {
        return this.pttBinding && this.pttBinding.type === "mouse" && event.button === this.pttBinding.button;
    }

    // ==================================================
    // Input Helpers
    // ==================================================

    #isEditableTarget(target) {
        if (!(target instanceof HTMLElement)) return false;
        if (target.isContentEditable) return true;

        const tagName = target.tagName;
        return tagName === "INPUT" || tagName === "TEXTAREA" || tagName === "SELECT";
    }

    #registerHoldButton(button, sourcePrefix) {
        button.addEventListener("pointerdown", (event) => {
            if (!this.pttChrome) return;

            event.preventDefault();
            const sourceId = `${sourcePrefix}:${event.pointerId}`;
            this.#addPttSource(sourceId);

            if (button.setPointerCapture) {
                button.setPointerCapture(event.pointerId);
            }
        });

        const releasePointer = (event) => {
            const sourceId = `${sourcePrefix}:${event.pointerId}`;
            this.#removePttSource(sourceId);
        };

        button.addEventListener("pointerup", releasePointer);
        button.addEventListener("pointercancel", releasePointer);
        button.addEventListener("lostpointercapture", releasePointer);
        button.addEventListener("contextmenu", (event) => event.preventDefault());
    }

    #pollGamepads() {
        const gamepads = navigator.getGamepads ? navigator.getGamepads() : [];

        if (this.bindingCaptureActive) {
            for (const gamepad of gamepads) {
                if (!gamepad) continue;

                const pressedIndex = gamepad.buttons.findIndex((button) => button.pressed || button.value > 0.5);
                if (pressedIndex !== -1) {
                    this.#capturePttBinding({ type: "gamepad", buttonIndex: pressedIndex });
                    break;
                }
            }
        }

        if (this.pttChrome && this.pttBinding && this.pttBinding.type === "gamepad") {
            for (const gamepad of gamepads) {
                if (!gamepad) continue;

                const button = gamepad.buttons[this.pttBinding.buttonIndex];
                const sourceId = `gamepad:${gamepad.index}:${this.pttBinding.buttonIndex}`;
                if (button && (button.pressed || button.value > 0.5)) {
                    this.#addPttSource(sourceId);
                } else {
                    this.#removePttSource(sourceId);
                }
            }
        }

        window.requestAnimationFrame(() => this.#pollGamepads());
    }
}
