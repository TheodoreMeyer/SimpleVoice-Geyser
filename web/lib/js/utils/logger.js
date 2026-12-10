/**
 * DOM-free log sink for the protocol library.
 * Default UI installs its own handler (chat panel) after {@link SvgClient#start}.
 */
export class Logger {

    static handler = console.log;

    /**
     * @param {(msg: string, html?: string|null) => void} handler
     */
    static setHandler(handler) {
        Logger.handler = handler;
    }

    /**
     * @param {string} msg
     * @param {string} [html]
     */
    static log(msg, html) {
        Logger.handler(msg, html);
    }

    /**
     * @param {string} msg
     */
    static debug(msg) {
        console.log(`[DEBUG]: ` + msg);
    }
}
