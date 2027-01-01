/**
 * Connected-player identity: compact MC head chip + optional full-skin sidebar.
 * Default = head chip; toggle expands a full-body panel beside the main UI.
 */

import { SvgLang } from "./utils/lang.js";
import { setSkinHead } from "./skin-head.js";
const VIEW_KEY = "svg.ui.skinView";
const SKIN_FALLBACK = "images/v2/mic.png";

/** @type {import("./svg-api.js").SvgClient|null} */
let identityClient = null;

/** @type {string} */
let currentName = "";
/** @type {string|null} */
let currentUuid = null;
let currentSkin = null;
/** @type {"head"|"full"} */
let viewMode = "head";
/** @type {number} */
let skinRequestId = 0;

/**
 * @returns {"head"|"full"}
 */
function readStoredView() {
    try {
        const v = localStorage.getItem(VIEW_KEY);
        return v === "full" ? "full" : "head";
    } catch {
        return "head";
    }
}

/**
 * @param {"head"|"full"} mode
 */
function persistView(mode) {
    try {
        localStorage.setItem(VIEW_KEY, mode);
    } catch {
        // ignore
    }
}

/**
 * @param {HTMLImageElement|null} img
 * @param {string} url
 */
function setSkinImage(img, url) {
    if (!img) {
        return;
    }
    img.referrerPolicy = "no-referrer";
    img.onerror = () => {
        img.onerror = null;
        img.src = SKIN_FALLBACK;
    };
    img.src = url || SKIN_FALLBACK;
}

function els() {
    return {
        chip: document.getElementById("playerIdentityChip"),
        head: /** @type {HTMLImageElement|null} */ (document.getElementById("playerIdentityHead")),
        chipName: document.getElementById("playerIdentityChipName"),
        chipPrefix: document.getElementById("playerIdentityChipPrefix"),
        statusLabel: document.querySelector('[data-svg="form.status"]'),
        sidebar: document.getElementById("playerSkinSidebar"),
        sidebarName: document.getElementById("playerSkinSidebarName"),
        sidebarPrefix: document.getElementById("playerSkinSidebarPrefix"),
        bodyImg: /** @type {HTMLImageElement|null} */ (document.getElementById("playerSkinBody")),
        stage: document.getElementById("mainStage"),
        closeBtn: document.getElementById("playerSkinSidebarClose")
    };
}

function refreshLabels() {
    const { chip, chipPrefix, sidebarPrefix, chipName, sidebarName } = els();
    const prefix = SvgLang.string("statusConnectedAsPrefix") || "Connected as";
    if (chipPrefix) {
        chipPrefix.textContent = prefix;
    }
    if (sidebarPrefix) {
        sidebarPrefix.textContent = `${prefix}:`;
    }
    if (chipName && currentName) {
        chipName.textContent = currentName;
    }
    if (sidebarName && currentName) {
        sidebarName.textContent = currentName;
    }
    if (chip) {
        chip.title = SvgLang.string("playerIdentityToggleTitle") || "Toggle full skin view";
    }
}

function refreshSkins() {
    const { head, bodyImg } = els();
    if (head) setSkinHead(head, currentSkin);
    const req = ++skinRequestId;
    if (viewMode !== "full") return;
    const name = currentName;
    const uuid = currentUuid;
    void identityClient?.resolveSkinIdentifier(name, uuid).then((key) => {
        if (req !== skinRequestId) {
            return;
        }
        setSkinImage(bodyImg, identityClient.mcHeadsUrl(key, "body", 220));
    });
}

/**
 * @param {"head"|"full"} mode
 * @param {{ animate?: boolean }} [opts]
 */
function applyView(mode, opts = {}) {
    viewMode = mode === "full" ? "full" : "head";
    persistView(viewMode);
    const { chip, sidebar, stage } = els();
    const full = viewMode === "full";
    if (full) refreshSkins();
    else skinRequestId++;
    document.body.classList.toggle("skin-sidebar-open", full);
    stage?.classList.toggle("skin-sidebar-open", full);
    sidebar?.classList.toggle("is-open", full);
    sidebar?.setAttribute("aria-hidden", full ? "false" : "true");
    chip?.setAttribute("aria-expanded", full ? "true" : "false");
    chip?.classList.toggle("is-expanded", full);
    if (!opts.animate && sidebar) {
        sidebar.classList.add("no-anim");
        requestAnimationFrame(() => sidebar.classList.remove("no-anim"));
    }
}

function toggleView() {
    applyView(viewMode === "full" ? "head" : "full", { animate: true });
}

/**
 * @param {string} username
 * @param {string|null|undefined} [uuid]
 */
export function showPlayerIdentity(username, uuid) {
    currentName = String(username || "").trim();
    if (uuid) {
        currentUuid = String(uuid).trim();
    }
    const { chip, statusLabel } = els();
    refreshLabels();
    refreshSkins();
    statusLabel?.classList.add("player-identity-hidden");
    if (chip) {
        chip.hidden = false;
        chip.classList.remove("dev-hidden");
        chip.setAttribute("aria-hidden", "false");
    }
    applyView(readStoredView(), { animate: false });
}

export function hidePlayerIdentity() {
    currentName = "";
    currentUuid = null;
    currentSkin = null;
    skinRequestId++;
    const { chip, statusLabel, sidebar, stage, bodyImg } = els();
    if (bodyImg) bodyImg.removeAttribute("src");
    if (chip) {
        chip.hidden = true;
        chip.classList.add("dev-hidden");
        chip.setAttribute("aria-hidden", "true");
    }
    statusLabel?.classList.remove("player-identity-hidden");
    document.body.classList.remove("skin-sidebar-open");
    stage?.classList.remove("skin-sidebar-open");
    sidebar?.classList.remove("is-open");
    sidebar?.setAttribute("aria-hidden", "true");
    viewMode = "head";
}

/**
 * Prefer UUID when groups/roster later reveals the local player.
 * @param {string|null|undefined} uuid
 */
export function setPlayerIdentityUuid(uuid) {
    const next = String(uuid || "").trim();
    if (!next || next === currentUuid) {
        return;
    }
    currentUuid = next;
    if (currentName) {
        refreshSkins();
    }
}

export function initPlayerIdentity(client) {
    identityClient = client;
    client.registerEvent(client.Event.SELF_SKIN, (skin) => {
        currentSkin = skin;
        const { head } = els();
        if (head) setSkinHead(head, currentSkin);
    }, true);
    viewMode = readStoredView();
    const { chip, closeBtn } = els();
    chip?.addEventListener("click", () => {
        if (!currentName) {
            return;
        }
        toggleView();
    });
    closeBtn?.addEventListener("click", () => applyView("head", { animate: true }));

    // Collapse on Escape
    document.addEventListener("keydown", (e) => {
        if (e.key === "Escape" && viewMode === "full") {
            applyView("head", { animate: true });
        }
    });
}
