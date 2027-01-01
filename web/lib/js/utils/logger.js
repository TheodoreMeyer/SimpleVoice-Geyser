/**
 * DOM-free log sink for the protocol library.
 * {@link SvgClient} forwards lines on {@code Event.LOG}; default UI listens there.
 */

/** @type {((msg: string, html?: string|null) => void)|null} */
let sink = null;

export const Logger = {
    /**
     * Optional host callback (SvgClient wires this to Event.LOG).
     * @param {((msg: string, html?: string|null) => void)|null} handler
     */
    setSink(handler) {
        sink = typeof handler === "function" ? handler : null;
    },

    /**
     * @param {string} msg
     * @param {string} [html]
     */
    log(msg, html) {
        if (sink) {
            sink(msg, html ?? null);
            return;
        }
        console.log(msg, html ?? "");
    },

    /**
     * @param {string} msg
     */
    debug(msg) {
        console.log(`[DEBUG]: ` + msg);
    }
};
