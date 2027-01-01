import {SvgLang} from "./utils/lang.js";
import {createSkinHead} from "./skin-head.js";
import {bindPasswordReveal} from "./utils/password-reveal.js";
import {setPlayerIdentityUuid} from "./player-identity.js";

/**
 * Format amplification like SVC Java: 100% → "0%", 105% → "+5%", 80% → "-20%".
 * @param {number} percent
 * @returns {string}
 */
function formatAmplification(percent) {
    const delta = Math.round(percent) - 100;
    if (delta > 0) {
        return `+${delta}%`;
    }
    return `${delta}%`;
}

/**
 * SVC-style Groups list + in-group menu for the web client.
 */
export class GroupsUI {
    /**
     * @param {{
     *   listEl: HTMLElement,
     *   openCurrentBtn?: HTMLButtonElement,
     *   passwordInput: HTMLInputElement,
     *   joinSubmitBtn?: HTMLButtonElement,
     *   leaveBtn: HTMLButtonElement,
     *   menuTitleEl?: HTMLElement,
     *   menuMembersEl?: HTMLElement,
     *   createNameInput?: HTMLInputElement,
     *   createPasswordInput?: HTMLInputElement,
     *   createTypeSelect?: HTMLButtonElement|HTMLSelectElement,
     *   createTypeHintEl?: HTMLElement,
     *   createSubmitBtn?: HTMLButtonElement,
     *   joinGroup: (name: string, password: string) => void,
     *   leaveGroup: () => void,
     *   createGroup: (name: string, password: string, type?: string) => void,
     *   openGroupMenu: () => void,
     *   openGroupsList: () => void,
     *   openPasswordScreen: () => void,
     *   client: import("./svg-api.js").SvgClient
     * }} options
     */
    constructor(options) {
        this.client = options.client;
        this.listEl = options.listEl;
        this.openCurrentBtn = options.openCurrentBtn || null;
        this.passwordInput = options.passwordInput;
        this.joinSubmitBtn = options.joinSubmitBtn || null;
        this.leaveBtn = options.leaveBtn;
        this.menuTitleEl = options.menuTitleEl || null;
        this.menuMembersEl = options.menuMembersEl || null;
        this.createNameInput = options.createNameInput || null;
        this.createPasswordInput = options.createPasswordInput || null;
        this.createTypeSelect = options.createTypeSelect || null;
        this.createTypeHintEl = options.createTypeHintEl || null;
        this.createSubmitBtn = options.createSubmitBtn || null;
        this.joinGroup = options.joinGroup;
        this.leaveGroup = options.leaveGroup;
        this.createGroup = options.createGroup;
        this.openGroupMenu = options.openGroupMenu;
        this.openGroupsList = options.openGroupsList;
        this.openPasswordScreen = options.openPasswordScreen;
        /** @type {{ name: string, type?: string, hasPassword?: boolean }[]} */
        this.groups = [];
        /** @type {{ uuid: string, name: string, self?: boolean }[]} */
        this.members = [];
        /** @type {string|null} */
        this.current = null;
        /** @type {string|null} */
        this.currentType = null;
        this.currentHasPassword = false;
        /** @type {string|null} pending group to open after join/create */
        this._pendingOpen = null;
        /** @type {string|null} locked group awaiting password */
        this._passwordTarget = null;
        /** @type {(() => void)|null} */
        this._unsubSpeaking = null;
        /** @type {(() => void)|null} */
        this._unsubVolumes = null;
        this.localSpeaking = false;
    }

    init() {
        this._onSpeaking = () => this.#refreshSpeakingUi();
        this._onVolumes = () => {
            // Re-render mute badges / slider values without dropping hover focus awkwardly:
            // only refresh badges if the menu is mounted.
            this.#refreshVolumeUi();
        };
        this.client.registerEvent(this.client.Event.SPEAKING_CHANGE, this._onSpeaking, true);
        this.client.registerEvent(this.client.Event.LOCAL_SPEAKING_CHANGE, (speaking) => {
            this.localSpeaking = speaking;
            this.#refreshSpeakingUi();
        }, true);
        this.client.registerEvent(this.client.Event.VOLUMES_CHANGE, this._onVolumes, true);
        this.leaveBtn?.addEventListener("click", () => {
            this._pendingOpen = null;
            this.leaveGroup();
            this.openGroupsList?.();
        });
        this.openCurrentBtn?.addEventListener("click", () => {
            if (this.current) {
                this.openGroupMenu?.();
            }
        });
        this.joinSubmitBtn?.addEventListener("click", () => this.#submitPasswordJoin());
        this.passwordInput?.addEventListener("keydown", (e) => {
            if (e.key === "Enter") {
                e.preventDefault();
                this.#submitPasswordJoin();
            }
        });
        // Minecraft-style cycle button: each click advances Isolated → Normal → Open.
        this.createTypeSelect?.addEventListener("click", () => {
            this.#cycleCreateType();
        });
        this.createTypeSelect?.addEventListener("change", () => this.#syncCreateTypeUi());
        this.createSubmitBtn?.addEventListener("click", () => {
            const name = String(this.createNameInput?.value || "").trim();
            if (!name) {
                this.createNameInput?.focus();
                return;
            }
            const password = String(this.createPasswordInput?.value || "");
            const type = this.#getCreateType();
            this._pendingOpen = name;
            this.createGroup(name, password, type);
            if (this.createNameInput) {
                this.createNameInput.value = "";
            }
            if (this.createPasswordInput) {
                this.createPasswordInput.value = "";
            }
            this.#setCreateType("isolated");
        });
        this.#syncCreateTypeUi();
        bindPasswordReveal(
            this.passwordInput,
            document.querySelector('[data-svg="ui.password-reveal-group"]')
        );
        bindPasswordReveal(
            this.createPasswordInput,
            document.querySelector('[data-svg="ui.password-reveal-create"]')
        );
        this.render();
    }

    /** @returns {"isolated"|"normal"|"open"} */
    #getCreateType() {
        const el = this.createTypeSelect;
        if (!el) {
            return "isolated";
        }
        const raw = (el.dataset?.value || el.value || "isolated").trim().toLowerCase();
        if (raw === "open" || raw === "normal" || raw === "isolated") {
            return raw;
        }
        return "isolated";
    }

    /** @param {"isolated"|"normal"|"open"} type */
    #setCreateType(type) {
        const el = this.createTypeSelect;
        if (!el) {
            return;
        }
        const next = type === "open" || type === "normal" ? type : "isolated";
        if (el.dataset) {
            el.dataset.value = next;
        }
        if ("value" in el) {
            el.value = next;
        }
        this.#syncCreateTypeUi();
    }

    #cycleCreateType() {
        const order = ["isolated", "normal", "open"];
        const current = this.#getCreateType();
        const next = order[(order.indexOf(current) + 1) % order.length];
        this.#setCreateType(/** @type {"isolated"|"normal"|"open"} */ (next));
    }

    #syncCreateTypeUi() {
        const type = this.#getCreateType();
        if (this.createTypeSelect && this.createTypeSelect.tagName === "BUTTON") {
            SvgLang.setElement(
                this.createTypeSelect,
                () => {
                    const t = this.#getCreateType();
                    const label =
                        t === "open"
                            ? (SvgLang.string("groupTypeOpen") || "Open")
                            : t === "normal"
                                ? (SvgLang.string("groupTypeNormal") || "Normal")
                                : (SvgLang.string("groupTypeIsolated") || "Isolated");
                    const prefix = SvgLang.string("createGroupTypeLabel") || "Group Type";
                    return `${prefix}: ${label}`;
                }
            );
        }
        if (!this.createTypeHintEl) {
            return;
        }
        const key =
            type === "open"
                ? "createGroupTypeHintOpen"
                : type === "normal"
                    ? "createGroupTypeHintNormal"
                    : "createGroupTypeHintIsolated";
        const fallback =
            type === "open"
                ? "Party line: nearby players outside the group can hear you too."
                : type === "normal"
                    ? "Outsiders cannot hear you. You can still hear nearby players outside the group."
                    : "Only group members hear each other. Nearby outsiders cannot hear you, and you cannot hear them.";
        this.createTypeHintEl.setAttribute("svg-lang", key);
        SvgLang.setElement(this.createTypeHintEl, () => SvgLang.string(key) || fallback);
    }

    /**
     * @param {{
     *   groups?: any[],
     *   current?: string|null,
     *   members?: any[],
     *   currentType?: string|null,
     *   currentHasPassword?: boolean
     * }} data
     */
    update(data) {
        const prev = this.current;
        this.groups = Array.isArray(data?.groups) ? data.groups : [];
        const cur = data?.current;
        this.current = cur && cur !== "null" ? String(cur) : null;
        this.currentType = data?.currentType && data.currentType !== "null"
            ? String(data.currentType)
            : null;
        this.currentHasPassword = !!data?.currentHasPassword;
        this.members = Array.isArray(data?.members) ? data.members : [];

        if (this.current !== prev && this.passwordInput) {
            this.passwordInput.value = "";
        }

        // Keep _pendingOpen across a transient current=null broadcast that fires
        // when SVC CreateGroupEvent runs before connection.setGroup.
        const shouldOpen =
            this._pendingOpen
            && this.current
            && this.current.toLowerCase() === this._pendingOpen.toLowerCase();
        if (shouldOpen) {
            this._pendingOpen = null;
            this.openGroupMenu?.();
        }

        this.render();
    }

    reset() {
        this.groups = [];
        this.members = [];
        this.current = null;
        this.currentType = null;
        this.currentHasPassword = false;
        this._pendingOpen = null;
        this._passwordTarget = null;
        if (this.passwordInput) {
            this.passwordInput.value = "";
        }
        if (this.createNameInput) {
            this.createNameInput.value = "";
        }
        if (this.createPasswordInput) {
            this.createPasswordInput.value = "";
        }
        this.#setCreateType("isolated");
        this.render();
    }

    render() {
        this.#renderOpenCurrent();
        this.#renderList();
        this.#renderMenu();
    }

    #renderOpenCurrent() {
        if (!this.openCurrentBtn) {
            return;
        }
        if (!this.current) {
            this.openCurrentBtn.classList.add("dev-hidden");
            this.openCurrentBtn.textContent = "";
            return;
        }
        this.openCurrentBtn.classList.remove("dev-hidden");
        const openLabel = SvgLang.string("groupOpenMenuBtn") || "Open group";
        this.openCurrentBtn.textContent = `${openLabel}: ${this.current}`;
    }

    #renderList() {
        if (!this.listEl) {
            return;
        }
        this.listEl.replaceChildren();

        if (this.groups.length === 0) {
            const empty = document.createElement("div");
            empty.className = "svcListRow svcListRowStatic";
            SvgLang.setElement(empty, "groupsEmptyLabel");
            this.listEl.appendChild(empty);
            return;
        }

        for (const group of this.groups) {
            if (!group?.name) {
                continue;
            }
            const isCurrent = group.name === this.current;
            const row = document.createElement("button");
            row.type = "button";
            row.className = "svcListRow";
            if (isCurrent) {
                row.classList.add("svcGroupRowJoined");
            }

            if (group.hasPassword) {
                const lock = document.createElement("span");
                lock.className = "svcGroupLock";
                lock.title = SvgLang.string("groupHasPasswordHint") || "Password required";
                lock.setAttribute("aria-hidden", "true");
                row.appendChild(lock);
            }

            const body = document.createElement("span");
            body.className = "svcListLabel mcTextStyle2";
            body.textContent = group.name;
            row.appendChild(body);

            const badge = document.createElement("span");
            badge.className = "svcGroupBadge mcTextStyle1";
            if (isCurrent) {
                badge.classList.add("svcGroupBadgeJoined");
                badge.textContent = SvgLang.string("groupJoinedBadge") || "Joined";
            } else if (group.hasPassword) {
                badge.textContent = SvgLang.string("groupLockedBadge") || "Locked";
            } else {
                badge.textContent = SvgLang.string("groupOpenBadge") || "Open";
            }
            row.appendChild(badge);

            row.addEventListener("click", () => this.#onGroupClick(group));
            this.listEl.appendChild(row);
        }
    }

    /**
     * @param {{ name: string, hasPassword?: boolean }} group
     */
    #onGroupClick(group) {
        if (group.name === this.current) {
            this.openGroupMenu?.();
            return;
        }
        if (group.hasPassword) {
            this._passwordTarget = group.name;
            if (this.passwordInput) {
                this.passwordInput.value = "";
            }
            this.openPasswordScreen?.();
            queueMicrotask(() => this.passwordInput?.focus());
            return;
        }
        this._pendingOpen = group.name;
        this.joinGroup(group.name, "");
    }

    #submitPasswordJoin() {
        const name = this._passwordTarget;
        if (!name) {
            this.openGroupsList?.();
            return;
        }
        const password = String(this.passwordInput?.value || "");
        if (!password) {
            this.passwordInput?.focus();
            return;
        }
        this._pendingOpen = name;
        this.joinGroup(name, password);
    }

    #renderMenu() {
        if (this.menuTitleEl) {
            if (this.current) {
                const type = (this.currentType || "OPEN").toUpperCase();
                const typeLabel =
                    type === "NORMAL"
                        ? (SvgLang.string("groupTypeNormal") || "Normal")
                        : type === "ISOLATED"
                            ? (SvgLang.string("groupTypeIsolated") || "Isolated")
                            : (SvgLang.string("groupTypeOpen") || "Open");
                this.menuTitleEl.textContent = `${this.current} (${typeLabel})`;
            } else {
                this.menuTitleEl.textContent = SvgLang.string("groupsTitle") || "Groups";
            }
        }

        if (!this.menuMembersEl) {
            return;
        }
        this.menuMembersEl.replaceChildren();

        if (!this.current) {
            const empty = document.createElement("div");
            empty.className = "svcListRow svcListRowStatic";
            SvgLang.setElement(empty, "groupNoneLabel");
            this.menuMembersEl.appendChild(empty);
            return;
        }

        if (this.members.length === 0) {
            const empty = document.createElement("div");
            empty.className = "svcListRow svcListRowStatic";
            SvgLang.setElement(empty, "groupMembersEmptyLabel");
            this.menuMembersEl.appendChild(empty);
            return;
        }

        for (const member of this.members) {
            this.menuMembersEl.appendChild(this.#buildMemberRow(member));
        }
    }

    /**
     * @param {{ uuid?: string, name?: string, self?: boolean }} member
     */
    #buildMemberRow(member) {
        const row = document.createElement("div");
        row.className = "svcListRow svcListRowStatic svcMemberRow";
        if (member.uuid) {
            row.dataset.memberUuid = String(member.uuid).toLowerCase();
        }
        if (member.self) {
            row.classList.add("svcMemberSelf");
            if (member.uuid) {
                // Prefer UUID for skin lookups (Bedrock / Floodgate names).
                setPlayerIdentityUuid(member.uuid);
            }
        }

        const avatarWrap = document.createElement("span");
        avatarWrap.className = "svcMemberAvatarWrap";

        const avatar = createSkinHead(member.skin, "svcMemberAvatar");
        avatarWrap.appendChild(avatar);

        const muteBadge = document.createElement("span");
        muteBadge.className = "svcMemberMuteBadge";
        muteBadge.setAttribute("aria-hidden", "true");
        avatarWrap.appendChild(muteBadge);

        const name = document.createElement("span");
        name.className = "svcListLabel mcTextStyle2";
        name.textContent = member.name || "?";

        row.appendChild(avatarWrap);
        row.appendChild(name);

        if (member.self) {
            const you = document.createElement("span");
            you.className = "svcGroupBadge svcGroupBadgeJoined mcTextStyle1";
            you.textContent = SvgLang.string("groupYouBadge") || "You";
            row.appendChild(you);
        } else if (member.uuid) {
            row.classList.add("svcMemberRowInteractive");
            row.appendChild(this.#buildHoverVolume(member.uuid, member.name || "?"));
        }

        this.#applyMemberUiState(row, member.uuid, !!member.self);
        return row;
    }

    /**
     * @param {string} uuid
     * @param {string} displayName
     */
    #buildHoverVolume(uuid, displayName) {
        const panel = document.createElement("div");
        panel.className = "svcMemberVolume";

        const ampLabel = document.createElement("span");
        ampLabel.className = "mcTextStyle1 svcMemberVolumeAmp";
        const percent = this.client.voice.getPlayerPercent(uuid);
        const updateAmp = (p) => {
            const prefix = SvgLang.string("volumeAmplificationPrefix") || "Amplification: ";
            ampLabel.textContent = `${prefix}${formatAmplification(p)}`;
        };
        updateAmp(percent);

        const slider = document.createElement("input");
        slider.type = "range";
        slider.className = "volumeSlider svcMcSlider svcMemberVolumeSlider";
        slider.min = "0";
        slider.max = "400";
        slider.value = String(percent);
        slider.setAttribute("aria-label", `Volume ${displayName}`);
        slider.addEventListener("input", () => {
            const value = Number(slider.value) || 0;
            updateAmp(value);
            // SVC-style mute: 0% only — clear muted flag and persist locally.
            this.client.voice.setPlayer(uuid, value, false, { notify: true });
        });
        // Keep hover panel open while dragging.
        slider.addEventListener("pointerdown", (e) => e.stopPropagation());

        panel.appendChild(ampLabel);
        panel.appendChild(slider);
        return panel;
    }

    /**
     * @param {HTMLElement} row
     * @param {string|undefined} uuid
     * @param {boolean} self
     */
    #applyMemberUiState(row, uuid, self) {
        const avatar = row.querySelector(".svcMemberAvatar");
        if (avatar) {
            avatar.classList.toggle("svcMemberSpeaking", self ? this.localSpeaking : !!(uuid && this.client.voice.isSpeaking(uuid)));
        }
        const muted = !self && !!uuid && this.client.voice.getPlayerPercent(uuid) <= 0;
        row.classList.toggle("svcMemberMuted", muted);
        const slider = row.querySelector(".svcMemberVolumeSlider");
        const amp = row.querySelector(".svcMemberVolumeAmp");
        if (slider instanceof HTMLInputElement && uuid) {
            const percent = this.client.voice.getPlayerPercent(uuid);
            if (document.activeElement !== slider) {
                slider.value = String(percent);
            }
            if (amp) {
                const prefix = SvgLang.string("volumeAmplificationPrefix") || "Amplification: ";
                amp.textContent = `${prefix}${formatAmplification(percent)}`;
            }
        }
    }

    #refreshSpeakingUi() {
        if (!this.menuMembersEl) {
            return;
        }
        for (const row of this.menuMembersEl.querySelectorAll(".svcMemberRow")) {
            const uuid = row.getAttribute("data-member-uuid");
            const avatar = row.querySelector(".svcMemberAvatar");
            if (avatar) {
                const self = row.classList.contains("svcMemberSelf");
                avatar.classList.toggle("svcMemberSpeaking", self ? this.localSpeaking : !!(uuid && this.client.voice.isSpeaking(uuid)));
            }
        }
    }

    #refreshVolumeUi() {
        if (!this.menuMembersEl) {
            return;
        }
        for (const row of this.menuMembersEl.querySelectorAll(".svcMemberRow")) {
            const uuid = row.getAttribute("data-member-uuid") || undefined;
            const self = row.classList.contains("svcMemberSelf");
            this.#applyMemberUiState(/** @type {HTMLElement} */ (row), uuid, self);
        }
    }
}
