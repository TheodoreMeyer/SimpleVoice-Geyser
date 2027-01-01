const FALLBACK = "images/v2/mic.png";

export function setSkinHead(element, texture) {
    element.replaceChildren();
    const fallback = document.createElement("img");
    fallback.alt = "";
    fallback.className = "skinHeadFallback";
    fallback.src = FALLBACK;
    element.appendChild(fallback);
    if (typeof texture !== "string" || !/^[0-9a-f]{1,64}$/i.test(texture)) return;

    const url = `https://textures.minecraft.net/texture/${texture.toLowerCase()}`;
    const face = document.createElement("img");
    const overlay = document.createElement("img");
    face.alt = "";
    overlay.alt = "";
    face.className = "skinHeadFace";
    overlay.className = "skinHeadOverlay";
    face.referrerPolicy = "no-referrer";
    overlay.referrerPolicy = "no-referrer";
    face.hidden = true;
    overlay.hidden = true;
    face.onload = () => {
        if (!face.isConnected) return;
        fallback.hidden = true;
        face.hidden = false;
        overlay.hidden = false;
    };
    face.onerror = () => {
        face.remove();
        overlay.remove();
        fallback.hidden = false;
    };
    face.src = url;
    overlay.src = url;
    element.append(face, overlay);
}

export function createSkinHead(texture, className) {
    const element = document.createElement("span");
    element.className = `skinHead ${className}`;
    element.setAttribute("aria-hidden", "true");
    setSkinHead(element, texture);
    return element;
}
