/**
 * Public event names for custom UIs wiring into {@link SvgClient}.
 * Values match the existing SvgWebSocket listener bus where possible.
 */
export const Event = Object.freeze({
    STATUS_CHANGE: "statusChange",
    MESSAGE: "message",
    VOICE_PLAYERS: "voicePlayers",
    GROUPS: "groups",
    /** Fired when the voice session ends (disconnect / leave). */
    LEAVE_VC: "leaveVc",
    SPEAKING_CHANGE: "speakingChange",
    VOLUMES_CHANGE: "volumesChange"
});

/**
 * Events a host page may ask the client to emit after wiring (optional hooks).
 */
export const CallableEvent = Object.freeze({
    ON_JOIN: "onJoin"
});
