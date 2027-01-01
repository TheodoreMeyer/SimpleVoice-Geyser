/**
 * Default-UI gamepad button labels. Index + family come from the library.
 */

const GAMEPAD_BUTTON_NAMES = {
    generic: [
        "Face Bottom (A / Cross / B)",
        "Face Right (B / Circle / A)",
        "Face Left (X / Square / Y)",
        "Face Top (Y / Triangle / X)",
        "Left Bumper",
        "Right Bumper",
        "Left Trigger",
        "Right Trigger",
        "View / Share",
        "Menu / Options",
        "Left Stick",
        "Right Stick",
        "D-Pad Up",
        "D-Pad Down",
        "D-Pad Left",
        "D-Pad Right",
        "Home",
        "Touchpad"
    ],
    xbox: [
        "A",
        "B",
        "X",
        "Y",
        "Left Bumper",
        "Right Bumper",
        "Left Trigger",
        "Right Trigger",
        "View",
        "Menu",
        "Left Stick",
        "Right Stick",
        "D-Pad Up",
        "D-Pad Down",
        "D-Pad Left",
        "D-Pad Right",
        "Xbox",
        "Share"
    ],
    playstation: [
        "Cross",
        "Circle",
        "Square",
        "Triangle",
        "L1",
        "R1",
        "L2",
        "R2",
        "Create",
        "Options",
        "L3",
        "R3",
        "D-Pad Up",
        "D-Pad Down",
        "D-Pad Left",
        "D-Pad Right",
        "PS",
        "Touchpad"
    ],
    nintendo: [
        "B",
        "A",
        "Y",
        "X",
        "L",
        "R",
        "ZL",
        "ZR",
        "Minus",
        "Plus",
        "Left Stick",
        "Right Stick",
        "D-Pad Up",
        "D-Pad Down",
        "D-Pad Left",
        "D-Pad Right",
        "Home",
        "Capture"
    ]
};

/**
 * @param {number} buttonIndex
 * @param {string} [family]
 * @returns {string}
 */
export function gamepadButtonLabel(buttonIndex, family = "generic") {
    const names = GAMEPAD_BUTTON_NAMES[family] || GAMEPAD_BUTTON_NAMES.generic;
    return names[buttonIndex] || GAMEPAD_BUTTON_NAMES.generic[buttonIndex] || `Button ${buttonIndex}`;
}
