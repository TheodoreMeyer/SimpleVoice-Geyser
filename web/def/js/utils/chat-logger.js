const TIMESTAMPS_KEY = "svg.chat.showTimestamps";

/** @type {ChatLogger|null} */
let activeChat = null;

/**
 * Append a default-UI chat line (PTT / settings notes). Timestamps stay local.
 * @param {string} msg
 * @param {string} [html]
 */
export function appendUiChat(msg, html) {
    activeChat?.handleMessage(msg, html);
}

/**
 * Default-UI chat panel wired to {@link SvgClient#sendChat}.
 */
export class ChatLogger {

    /**
     * @param {{
     *   logEl: HTMLElement,
     *   inputEl: HTMLInputElement,
     *   sendBtn: HTMLButtonElement,
     *   timestampsToggle?: HTMLInputElement|null
     * }} options
     * @param {{ sendChat: (msg: string) => void, registerEvent: Function, Event: object }} client
     */
    constructor(options, client) {
        this.options = options;
        this.client = client;
        this.showTimestamps = this.#loadTimestampsPref();
    }

    init() {
        activeChat = this;

        this.options.logEl.replaceChildren();
        this.#applyTimestampsClass();

        this.client.registerEvent(this.client.Event.LOG, (entry) => {
            const message = entry?.message || "";
            const html = entry?.html || null;
            if (message || html) {
                this.handleMessage(message, html);
            }
        }, true);

        const toggle = this.options.timestampsToggle;
        if (toggle) {
            toggle.checked = this.showTimestamps;
            toggle.addEventListener("change", () => {
                this.showTimestamps = !!toggle.checked;
                localStorage.setItem(TIMESTAMPS_KEY, this.showTimestamps ? "1" : "0");
                this.#applyTimestampsClass();
            });
        }

        this.options.sendBtn.addEventListener("click", () => {
            const msg = this.options.inputEl.value.trim();
            if (!msg) {
                return;
            }
            this.client.sendChat(msg);
            this.handleMessage("[You] " + msg);
            this.options.inputEl.value = "";
        });
    }

    /**
     * @param {string} msg
     * @param {string} [html]
     */
    handleMessage(msg, html) {
        const line = document.createElement("div");
        line.className = "chatLine";

        const time = document.createElement("span");
        time.className = "chatTime";
        time.textContent = `[${new Date().toLocaleTimeString()}] `;

        const body = document.createElement("span");
        body.className = "chatBody";
        if (html) {
            body.innerHTML = html;
        } else {
            body.textContent = msg;
        }

        line.append(time, body);
        this.options.logEl.appendChild(line);
        this.options.logEl.scrollTop = this.options.logEl.scrollHeight;
    }

    #loadTimestampsPref() {
        const saved = localStorage.getItem(TIMESTAMPS_KEY);
        if (saved === null) {
            return true;
        }
        return saved === "1" || saved === "true";
    }

    #applyTimestampsClass() {
        this.options.logEl.classList.toggle(
            "hide-chat-timestamps",
            !this.showTimestamps
        );
    }
}
