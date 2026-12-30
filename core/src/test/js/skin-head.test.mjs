import test from "node:test";
import assert from "node:assert/strict";
import {createSkinHead, setSkinHead} from "../../../../web/def/js/skin-head.js";

test("heads use only validated texture IDs and revert to the local image on failure", t => {
    const previous = globalThis.document;
    t.after(() => { globalThis.document = previous; });
    class Element {
        constructor() { this.children = []; this.isConnected = true; }
        setAttribute() {}
        appendChild(child) { child.parent = this; this.children.push(child); }
        append(...children) { children.forEach(child => this.appendChild(child)); }
        replaceChildren() { this.children = []; }
        remove() { this.parent.children = this.parent.children.filter(child => child !== this); }
    }
    globalThis.document = {createElement: () => new Element()};
    const head = createSkinHead("abc123", "test");
    assert.equal(head.children.length, 3);
    const [fallback, face, overlay] = head.children;
    assert.equal(face.src, "https://textures.minecraft.net/texture/abc123");
    assert.equal(face.referrerPolicy, "no-referrer");
    face.onload();
    assert.equal(fallback.hidden, true);
    assert.equal(overlay.hidden, false);
    face.onerror();
    assert.equal(fallback.hidden, false);
    assert.equal(head.children.length, 1);
    setSkinHead(head, "https://untrusted.example/texture/abc123");
    assert.equal(head.children.length, 1);
    assert.equal(head.children[0].src, "images/v2/mic.png");
});
