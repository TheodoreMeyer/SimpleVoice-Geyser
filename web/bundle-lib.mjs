import * as esbuild from "esbuild";
import {mkdirSync} from "node:fs";
import {dirname, resolve} from "node:path";
import {fileURLToPath} from "node:url";

const root = dirname(fileURLToPath(import.meta.url));
const outfile = resolve(root, "../build/web-bundle/svg.js");
mkdirSync(dirname(outfile), {recursive: true});

const projectVersion = JSON.stringify(process.env.SVG_PROJECT_VERSION || "unknown");
const buildId = JSON.stringify(process.env.SVG_BUILD_ID || "unknown");

await esbuild.build({
    entryPoints: [resolve(root, "lib/js/client.js")],
    bundle: true,
    format: "iife",
    platform: "browser",
    target: ["es2020"],
    minify: true,
    outfile,
    sourcemap: "external",
    define: {
        SVG_LIB_PROJECT_VERSION: projectVersion,
        SVG_LIB_BUILD_ID: buildId
    }
});
