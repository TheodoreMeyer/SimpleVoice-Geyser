import assert from "node:assert/strict";
import {readdirSync, readFileSync, statSync} from "node:fs";
import {join, relative} from "node:path";
import {fileURLToPath} from "node:url";

const root = fileURLToPath(new URL("../../../..", import.meta.url));
const defRoot = join(root, "web/def");
const libJsRoot = join(root, "web/lib/js");

/**
 * @param {string} dir
 * @param {(name: string) => boolean} pred
 * @returns {string[]}
 */
function walkFiles(dir, pred) {
    /** @type {string[]} */
    const out = [];
    for (const name of readdirSync(dir)) {
        const full = join(dir, name);
        const st = statSync(full);
        if (st.isDirectory()) {
            out.push(...walkFiles(full, pred));
        } else if (pred(name)) {
            out.push(full);
        }
    }
    return out;
}

const defJs = walkFiles(defRoot, (n) => n.endsWith(".js") || n.endsWith(".mjs") || n.endsWith(".html"));
const libLeak = /from\s+["'][^"']*lib\/js[^"']*["']|import\s*\(\s*["'][^"']*lib\/js/;
const bannedUi = /\b(STATUS_CHANGE|CLIENT_DISCONNECT|DisconnectPolicy|toggleMute|pttOn|pttOff|setMicIndicator|preferredMic|packetType|fatalAuthError)\b/;
for (const file of defJs) {
    const text = readFileSync(file, "utf8");
    assert.equal(
        libLeak.test(text),
        false,
        `def must not deep-import lib: ${relative(root, file)}`
    );
    if (file.endsWith(".js") || file.endsWith(".mjs")) {
        assert.equal(
            bannedUi.test(text),
            false,
            `def must not use removed split APIs: ${relative(root, file)}`
        );
    }
}

const libJs = walkFiles(libJsRoot, (n) => n.endsWith(".js") || n.endsWith(".mjs"));
const defLeak = /from\s+["'][^"']*def\/|import\s*\(\s*["'][^"']*def\//;
const bannedLib = /window\.audioElement|window\.PROJECT_VERSION|window\.BUILD_ID|images\/v2\/|GAMEPAD_BUTTON_NAMES/;
for (const file of libJs) {
    const text = readFileSync(file, "utf8");
    assert.equal(
        defLeak.test(text),
        false,
        `lib must not import def: ${relative(root, file)}`
    );
    assert.equal(
        bannedLib.test(text),
        false,
        `lib must not depend on default-UI assets or page globals: ${relative(root, file)}`
    );
}

console.log("web-import-ban.test.mjs ok");
