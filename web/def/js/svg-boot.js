/**
 * Default-page loader for svg.js.
 * Normal load: script src=svg.js, no sourceMappingURL, svg.js.map is not fetched.
 * Debug / svgMap(): fetch svg.js + svg.js.map and run svg.js with the map applied.
 */
(function () {
    const SVG_JS = "svg.js";
    const SVG_MAP = "svg.js.map";

    function pageUrl(path) {
        return new URL(path, window.location.href).href;
    }

    function debugOn() {
        try {
            if (window.debug === true) {
                return true;
            }
        } catch (e) { /* ignore */ }
        try {
            return localStorage.getItem("debug") === "true";
        } catch (e) {
            return false;
        }
    }

    function persistDebug() {
        try {
            localStorage.setItem("debug", "true");
        } catch (e) { /* ignore */ }
        try {
            window.__svgDebugFlag = true;
        } catch (e) { /* ignore */ }
    }

    function syncGet(url) {
        const xhr = new XMLHttpRequest();
        xhr.open("GET", url, false);
        xhr.send(null);
        if (xhr.status !== 0 && (xhr.status < 200 || xhr.status >= 300)) {
            throw new Error("GET " + url + " failed: " + xhr.status);
        }
        return xhr.responseText;
    }

    function writePlainSvgJs() {
        document.write('<script src="' + SVG_JS + '"><\/script>');
    }

    function writeMappedSvgJs() {
        const jsText = syncGet(pageUrl(SVG_JS)).replace(/<\/script/gi, "<\\/script");
        syncGet(pageUrl(SVG_MAP));
        const mapUrl = pageUrl(SVG_MAP);
        window.__SVG_MAPPED_LOAD__ = true;
        document.write(
            "<script>" + jsText + "\n//# sourceMappingURL=" + mapUrl + "\n<\/script>"
        );
    }

    function loadSvgJs() {
        if (window.__SVG_BOOT_LOADED__) {
            return;
        }
        window.__SVG_BOOT_LOADED__ = true;
        try {
            if (debugOn()) {
                writeMappedSvgJs();
                return;
            }
        } catch (e) {
            console.warn("[SVG] source map load failed; loading svg.js without maps", e);
        }
        writePlainSvgJs();
    }

    function svgMap() {
        persistDebug();
        if (window.__SVG_MAPPED_LOAD__) {
            return Promise.resolve(true);
        }
        return fetch(pageUrl(SVG_MAP), {cache: "no-store"}).then(function (res) {
            if (!res.ok) {
                throw new Error("svg.js.map HTTP " + res.status);
            }
            return res.text();
        }).then(function () {
            window.location.reload();
            return true;
        });
    }

    window.svgMap = svgMap;
    window.__SVG_BOOT__ = true;

    try {
        let flag = window.debug === true;
        try {
            if (localStorage.getItem("debug") === "true") {
                flag = true;
            }
        } catch (e) { /* ignore */ }
        Object.defineProperty(window, "debug", {
            configurable: true,
            enumerable: true,
            get: function () {
                return flag;
            },
            set: function (value) {
                flag = value === true;
                if (flag) {
                    svgMap();
                }
            }
        });
        if (flag) {
            persistDebug();
        }
    } catch (e) { /* ignore */ }

    loadSvgJs();
})();
