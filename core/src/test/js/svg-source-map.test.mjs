import assert from "node:assert/strict";
import {existsSync, readFileSync} from "node:fs";
import {dirname, join} from "node:path";
import {fileURLToPath} from "node:url";

const root = join(dirname(fileURLToPath(import.meta.url)), "../../../..");
const boot = readFileSync(join(root, "web/def/js/svg-boot.js"), "utf8");
const index = readFileSync(join(root, "web/def/index.html"), "utf8");
const client = readFileSync(join(root, "web/lib/js/client.js"), "utf8");

assert.match(index, /src="js\/svg-boot\.js"/);
assert.equal(index.includes('src="svg.js"'), false, "default page must load svg.js through boot");
assert.match(boot, /document\.write\('<script src="' \+ SVG_JS/);
assert.match(boot, /sourceMappingURL=/);
assert.match(boot, /function svgMap/);
assert.match(boot, /localStorage\.getItem\("debug"\) === "true"/);
assert.match(client, /globalThis\.svgMap/);
assert.equal(client.includes("source map at"), false);

const bundled = join(root, "build/web-bundle/svg.js");
const mapFile = join(root, "build/web-bundle/svg.js.map");
if (existsSync(bundled)) {
    const svg = readFileSync(bundled, "utf8");
    assert.equal(svg.includes("sourceMappingURL"), false, "normal svg.js must not link the map");
    assert.equal(existsSync(mapFile), true, "svg.js.map must still be produced");
    assert.match(svg, /svgMap/);
}

console.log("svg-source-map.test.mjs ok");
