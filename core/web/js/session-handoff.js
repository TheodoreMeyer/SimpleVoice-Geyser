/** Short-lived ticket handoff for the pop-out window. */

const CHANNEL = "svg.session.handoff.v1";
const TTL_MS = 30_000;

function newHandoffId() {
    if (typeof crypto !== "undefined" && typeof crypto.randomUUID === "function") {
        return crypto.randomUUID();
    }
    return `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 10)}`;
}

/** @param {{ticket?: string}} auth @returns {string|null} */
export function createHandoffPayload(auth) {
    const ticket = String(auth?.ticket || "");
    if (!ticket) return null;
    const id = newHandoffId();
    try {
        const bc = new BroadcastChannel(CHANNEL);
        const expires = Date.now() + TTL_MS;
        const onMsg = (ev) => {
            const data = ev.data;
            if (!data || data.id !== id) return;
            if (data.type === "ready" && Date.now() < expires) {
                bc.postMessage({type: "ticket", id, ticket});
            } else if (data.type === "ack") {
                bc.removeEventListener("message", onMsg);
                bc.close();
            }
        };
        bc.addEventListener("message", onMsg);
        setTimeout(() => {
            bc.removeEventListener("message", onMsg);
            bc.close();
        }, TTL_MS);
    } catch {
        return null;
    }
    return id;
}

export function peekHandoffIdFromLocation() {
    try {
        return new URLSearchParams(String(window.location.hash || "").replace(/^#/, "")).get("handoff");
    } catch {
        return null;
    }
}

export function clearHandoffHash() {
    try {
        const url = new URL(window.location.href);
        if (url.hash && url.hash.includes("handoff")) history.replaceState(null, "", `${url.pathname}${url.search}`);
    } catch {
        // ignore
    }
}

/** @param {number} [timeoutMs] @returns {Promise<{ticket: string}|null>} */
export function takeHandoffTicket(timeoutMs = 8000) {
    const id = peekHandoffIdFromLocation();
    clearHandoffHash();
    if (!id) return Promise.resolve(null);
    return new Promise((resolve) => {
        let settled = false;
        let bc;
        const done = (ticket) => {
            if (settled) return;
            settled = true;
            clearTimeout(timer);
            try {
                bc?.close();
            } catch { /* ignore */
            }
            resolve(ticket ? {ticket} : null);
        };
        const timer = setTimeout(() => done(null), timeoutMs);
        try {
            bc = new BroadcastChannel(CHANNEL);
            bc.addEventListener("message", (ev) => {
                const data = ev.data;
                if (!data || data.id !== id || data.type !== "ticket") return;
                if (typeof data.ticket !== "string" || !data.ticket) return done(null);
                try {
                    bc.postMessage({type: "ack", id});
                } catch { /* ignore */
                }
                done(data.ticket);
            });
            bc.postMessage({type: "ready", id});
        } catch {
            done(null);
        }
    });
}
