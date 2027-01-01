/**
 * Bridge to the bundled library global ({@code svg.js}).
 * Default UI modules must import from here — never from {@code web/lib/**}.
 *
 * Audio/volume/transmit APIs live on {@code client.voice}; do not call library events.
 */

const Api = globalThis.SvgClient;

if (!Api) {
    throw new Error("svg.js must load before UI modules (missing globalThis.SvgClient)");
}

export const SvgClient = Api;
/** Event name map from the library instance prototype. */
export const Event = Api.prototype.Event;
