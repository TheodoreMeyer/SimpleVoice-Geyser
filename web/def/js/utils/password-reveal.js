import {SvgLang} from "./lang.js";

/**
 * Toggle an input between type=password and type=text.
 * @param {HTMLInputElement|null|undefined} input
 * @param {HTMLButtonElement|null|undefined} button
 */
export function bindPasswordReveal(input, button) {
    if (!input || !button) {
        return;
    }
    const sync = () => {
        const showing = input.type === "text";
        button.setAttribute("aria-pressed", showing ? "true" : "false");
        const key = showing ? "passwordHide" : "passwordShow";
        button.setAttribute("svg-lang", key);
        button.textContent = SvgLang.string(key) || (showing ? "Hide" : "Show");
    };
    button.addEventListener("click", (e) => {
        e.preventDefault();
        input.type = input.type === "password" ? "text" : "password";
        sync();
        input.focus();
    });
    sync();
}
