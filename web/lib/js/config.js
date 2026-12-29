/**
 * Public web config fetched from {@code svg-web-config.json} (same origin / context path).
 * Validation lives here: invalid or missing fields keep their defaults.
 */

/**
 * Sanitized branding / join settings for {@link SvgClient#config}.
 *
 * @typedef {object} SvgWebConfig
 * @property {string|null} defaultLanguage Two-letter language code, or {@code null} when unset.
 * @property {string} serverName Trimmed display name; empty string when unset.
 * @property {string} tagline Trimmed tagline (may be empty).
 * @property {number} joinTimeoutSeconds Integer seconds, minimum 1. Default 60.
 * @property {"light"|"dark"} defaultTheme Theme when the browser has no stored preference.
 * @property {string} floodgateUsernamePrefix Bedrock / Floodgate name prefix. Default {@code "."}.
 * @property {"password"|"token"|"both"} authType Server login mode. Default {@code "password"}.
 */

/**
 * @returns {SvgWebConfig}
 */
export function defaultWebConfig() {
    return {
        defaultLanguage: null,
        serverName: "",
        tagline: "",
        joinTimeoutSeconds: 60,
        defaultTheme: "light",
        floodgateUsernamePrefix: ".",
        authType: "password"
    };
}

/**
 * Copy only valid fields from a raw JSON object onto {@link defaultWebConfig}.
 *
 * @param {unknown} data Parsed {@code svg-web-config.json}
 * @returns {SvgWebConfig}
 */
export function sanitizeWebConfig(data) {
    const config = defaultWebConfig();
    if (!data || typeof data !== "object") {
        return config;
    }
    const raw = /** @type {Record<string, unknown>} */ (data);
    if (typeof raw.defaultLanguage === "string" && raw.defaultLanguage.trim()) {
        config.defaultLanguage = raw.defaultLanguage.trim().toLowerCase().slice(0, 2);
    }
    if (typeof raw.serverName === "string" && raw.serverName.trim()) {
        config.serverName = raw.serverName.trim();
    }
    if (typeof raw.tagline === "string") {
        config.tagline = raw.tagline.trim();
    }
    if (Number.isFinite(raw.joinTimeoutSeconds)) {
        config.joinTimeoutSeconds = Math.max(1, Math.floor(Number(raw.joinTimeoutSeconds)));
    }
    if (typeof raw.defaultTheme === "string") {
        const theme = raw.defaultTheme.trim().toLowerCase();
        config.defaultTheme = theme === "light" || theme === "dark" ? theme : "light";
    }
    if (typeof raw.floodgateUsernamePrefix === "string") {
        config.floodgateUsernamePrefix = raw.floodgateUsernamePrefix;
    }
    config.authType = ["token", "both"].includes(/** @type {string} */ (raw.authType))
        ? /** @type {"token"|"both"} */ (raw.authType)
        : "password";
    return config;
}

/**
 * Fetch and sanitize {@code svg-web-config.json} relative to the page URL.
 *
 * @param {string|URL|Location} [pageLocation]
 * @returns {Promise<SvgWebConfig>}
 */
export async function fetchWebConfig(pageLocation) {
    try {
        const base = pageLocation
            ? String(pageLocation.href || pageLocation)
            : (typeof window !== "undefined" ? window.location.href : "http://localhost/");
        const url = new URL("svg-web-config.json", base);
        const response = await fetch(url.href, {cache: "no-store"});
        if (!response.ok) {
            return defaultWebConfig();
        }
        return sanitizeWebConfig(await response.json());
    } catch {
        return defaultWebConfig();
    }
}
