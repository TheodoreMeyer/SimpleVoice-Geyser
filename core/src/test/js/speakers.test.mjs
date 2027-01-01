import test from "node:test";
import assert from "node:assert/strict";
import {SpeakersUI} from "../../../../web/def/js/speakers.js";

test("the hub shows simultaneous remote and local speakers without rebuilding unchanged heads", t => {
    const previous = globalThis.document;
    t.after(() => { globalThis.document = previous; });
    class Element {
        constructor() { this.children = []; this.classes = new Set(); this.classList = {toggle: (name, on) => on ? this.classes.add(name) : this.classes.delete(name)}; this.attributes = {}; }
        setAttribute(name, value) { this.attributes[name] = value; }
        appendChild(child) { child.parent = this; this.children.push(child); }
        append(...children) { children.forEach(child => this.appendChild(child)); }
        replaceChildren() { this.children = []; }
        remove() { this.parent.children = this.parent.children.filter(child => child !== this); }
    }
    const root = new Element();
    const list = new Element();
    globalThis.document = {getElementById: id => id === "svcSpeakers" ? root : list, createElement: () => new Element()};
    const callbacks = new Map();
    const event = Object.fromEntries(["CLIENT_CONNECTED", "CLIENT_DISCONNECTED", "SELF_SKIN", "LOCAL_SPEAKING_CHANGE", "SPEAKING_CHANGE", "VOLUMES_CHANGE"].map(name => [name, name]));
    const rows = [{key: "uuid", uuid: "uuid", name: "Player", skin: "a1"}];
    let speaking = true;
    const client = {Event: event, registerEvent: (name, callback) => callbacks.set(name, callback), voice: {getVolumeRows: () => rows, isSpeaking: () => speaking}};
    new SpeakersUI(client);
    callbacks.get(event.CLIENT_CONNECTED)();
    assert.equal(root.hidden, false);
    assert.equal(list.children.length, 1);
    const remoteHead = list.children[0].children[0];
    callbacks.get(event.SELF_SKIN)("b2");
    callbacks.get(event.LOCAL_SPEAKING_CHANGE)(true);
    assert.equal(list.children.length, 2);
    assert.equal(list.children[0].children[0], remoteHead);
    speaking = false;
    callbacks.get(event.SPEAKING_CHANGE)();
    assert.equal(list.children.length, 1);
    callbacks.get(event.CLIENT_DISCONNECTED)();
    assert.equal(root.hidden, true);
    assert.equal(list.children.length, 0);
});

test("nearby quiet players stay visible and received speakers get an outline", t => {
    const previous = globalThis.document;
    t.after(() => { globalThis.document = previous; });
    class Element {
        constructor() { this.children = []; this.classes = new Set(); this.classList = {toggle: (name, on) => on ? this.classes.add(name) : this.classes.delete(name)}; this.attributes = {}; }
        setAttribute(name, value) { this.attributes[name] = value; }
        appendChild(child) { child.parent = this; this.children.push(child); }
        append(...children) { children.forEach(child => this.appendChild(child)); }
        replaceChildren() { this.children = []; }
        remove() { this.parent.children = this.parent.children.filter(child => child !== this); }
    }
    const elements = Object.fromEntries(["svcSpeakers", "svcSpeakersList", "svcGroupSpeakers", "svcGroupSpeakersList"].map(id => [id, new Element()]));
    globalThis.document = {getElementById: id => elements[id], createElement: () => new Element()};
    const callbacks = new Map();
    const event = Object.fromEntries(["CLIENT_CONNECTED", "CLIENT_DISCONNECTED", "SELF_SKIN", "LOCAL_SPEAKING_CHANGE", "SPEAKING_CHANGE", "VOLUMES_CHANGE"].map(name => [name, name]));
    const row = {key: "uuid", uuid: "uuid", name: "Player", nearby: true};
    let speaking = false;
    const client = {Event: event, registerEvent: (name, callback) => callbacks.set(name, [...(callbacks.get(name) || []), callback]), voice: {getVolumeRows: () => [row], isSpeaking: () => speaking}};
    new SpeakersUI(client);
    new SpeakersUI(client, "svcGroupSpeakers", "svcGroupSpeakersList");
    const emit = name => callbacks.get(name).forEach(callback => callback());
    emit(event.CLIENT_CONNECTED);
    for (const id of ["svcSpeakersList", "svcGroupSpeakersList"]) {
        assert.equal(elements[id].children.length, 1);
        assert.equal(elements[id].children[0].classes.has("svcSpeakerSpeaking"), false);
    }
    speaking = true;
    row.nearby = false;
    emit(event.SPEAKING_CHANGE);
    for (const id of ["svcSpeakersList", "svcGroupSpeakersList"]) {
        assert.equal(elements[id].children[0].classes.has("svcSpeakerSpeaking"), true);
        assert.match(elements[id].children[0].attributes["aria-label"], /Player/);
    }
    speaking = false;
    emit(event.SPEAKING_CHANGE);
    assert.equal(elements.svcSpeakersList.children.length, 0);
    assert.equal(elements.svcGroupSpeakersList.children.length, 0);
});
