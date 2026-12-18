/**
 * Browser audio capability information.
 *
 * @typedef {Object} AudioRuntime
 * @property {boolean} audioContextSupported
 * @property {boolean} workletSupported
 * @property {boolean} mediaDevicesSupported
 * @property {boolean} canCaptureMic
 * @property {boolean} canSelectOutput
 * @property {number} [sampleRate]
 * @property {string} degradedReason
 */

/**
 * Configuration accepted by SvgClient (UI-independent).
 * Chat DOM wiring belongs in the default UI, not the library.
 *
 * @typedef {Object} SvgClientOptions
 * @property {"password"|"token"|"both"} [authType] server auth mode from /web/config
 */

export {};
