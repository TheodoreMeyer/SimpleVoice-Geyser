/**
 * Bridge to the bundled library global ({@code /svg.js}).
 * Default UI modules must import from here — never from {@code web/lib/**}.
 */

const Api = globalThis.SvgClient;

if (!Api) {
    throw new Error("svg.js must load before UI modules (missing globalThis.SvgClient)");
}

export const SvgClient = Api;
export const Event = Api.Event;
export const CallableEvent = Api.CallableEvent;
export const Logger = Api.Logger;
export const DisconnectPolicy = Api.DisconnectPolicy;
export const DEFAULT_VAD_START = Api.DEFAULT_VAD_START;
export const DEFAULT_VAD_STOP = Api.DEFAULT_VAD_STOP;

export const SKIN_FALLBACK = Api.SKIN_FALLBACK;
export const setFloodgateUsernamePrefix = Api.setFloodgateUsernamePrefix.bind(Api);
export const mcHeadsUrl = Api.mcHeadsUrl.bind(Api);
export const resolveSkinIdentifier = Api.resolveSkinIdentifier.bind(Api);

export const getPrefs = Api.getPrefs.bind(Api);
export const setMaster = Api.setMaster.bind(Api);
export const isDeafened = Api.isDeafened.bind(Api);
export const toggleDeafen = Api.toggleDeafen.bind(Api);
export const setOther = Api.setOther.bind(Api);
export const setPlayer = Api.setPlayer.bind(Api);
export const getPlayerPercent = Api.getPlayerPercent.bind(Api);
export const getVolumeRows = Api.getVolumeRows.bind(Api);
export const isSpeaking = Api.isSpeaking.bind(Api);
export const onSpeakingChange = Api.onSpeakingChange.bind(Api);
export const onVolumesChange = Api.onVolumesChange.bind(Api);

export const getConnectedGamepad = Api.getConnectedGamepad.bind(Api);
export const getGamepadButtonName = Api.getGamepadButtonName.bind(Api);

export const createHandoffPayload = Api.createHandoffPayload.bind(Api);
export const takeHandoffTicket = Api.takeHandoffTicket.bind(Api);
export const savedLogin = Api.savedLogin.bind(Api);
