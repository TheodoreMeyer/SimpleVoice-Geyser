/**
 * Gamepad device helpers. Button labels are presentation and live in the UI.
 */

export function detectGamepadFamily(gamepadId = "") {
    const id = String(gamepadId || "").toLowerCase();
    if (id.includes("xbox") || id.includes("xinput")) return "xbox";
    if (id.includes("playstation") || id.includes("dualshock") || id.includes("dualsense") || id.includes("wireless controller")) return "playstation";
    if (id.includes("nintendo") || id.includes("switch") || id.includes("joy-con")) return "nintendo";
    return "generic";
}

export function getConnectedGamepad() {
    const gamepads = navigator.getGamepads ? navigator.getGamepads() : [];
    return Array.from(gamepads).find(Boolean) || null;
}
