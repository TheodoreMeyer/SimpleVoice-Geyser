/**
 * Protocol identity baked into {@code svg.js} at bundle time.
 * Direct module loads (Node tests) fall back to {@code "unknown"}.
 * The library must not read UI page globals for these values.
 */

export const PROJECT_VERSION =
    typeof SVG_LIB_PROJECT_VERSION !== "undefined" ? SVG_LIB_PROJECT_VERSION : "unknown";

export const BUILD_ID =
    typeof SVG_LIB_BUILD_ID !== "undefined" ? SVG_LIB_BUILD_ID : "unknown";
