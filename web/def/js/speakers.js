import {createSkinHead, setSkinHead} from "./skin-head.js";
import {SvgLang} from "./utils/lang.js";

export class SpeakersUI {
    constructor(client, rootId = "svcSpeakers", listId = "svcSpeakersList") {
        this.client = client;
        this.root = document.getElementById(rootId);
        this.list = document.getElementById(listId);
        this.connected = false;
        this.localSpeaking = false;
        this.selfSkin = null;
        this.items = new Map();
        client.registerEvent(client.Event.CLIENT_CONNECTED, () => {
            this.connected = true;
            this.render();
        }, true);
        client.registerEvent(client.Event.CLIENT_DISCONNECTED, () => {
            this.connected = false;
            this.localSpeaking = false;
            this.selfSkin = null;
            this.render();
        }, true);
        client.registerEvent(client.Event.SELF_SKIN, (skin) => {
            this.selfSkin = skin;
            this.render();
        }, true);
        client.registerEvent(client.Event.LOCAL_SPEAKING_CHANGE, (speaking) => {
            this.localSpeaking = speaking;
            this.render();
        }, true);
        client.registerEvent(client.Event.SPEAKING_CHANGE, () => this.render(), true);
        client.registerEvent(client.Event.VOLUMES_CHANGE, () => this.render(), true);
    }

    render() {
        if (!this.root || !this.list) return;
        const speakers = this.connected
            ? this.client.voice.getVolumeRows().filter(row => row.uuid && (row.nearby || this.client.voice.isSpeaking(row.uuid)))
            : [];
        if (this.connected && this.localSpeaking) {
            speakers.unshift({key: "self", name: SvgLang.string("groupYouBadge") || "You", skin: this.selfSkin});
        }
        this.root.hidden = speakers.length === 0;
        const keys = new Set(speakers.map(speaker => speaker.key));
        for (const [key, item] of this.items) {
            if (!keys.has(key)) {
                item.element.remove();
                this.items.delete(key);
            }
        }
        for (const speaker of speakers) {
            let item = this.items.get(speaker.key);
            if (!item) {
                const element = document.createElement("li");
                const head = createSkinHead(speaker.skin, "svcSpeakerHead");
                const name = document.createElement("span");
                element.append(head, name);
                this.list.appendChild(element);
                item = {element, head, name, skin: speaker.skin};
                this.items.set(speaker.key, item);
            } else if (item.skin !== speaker.skin) {
                setSkinHead(item.head, speaker.skin);
                item.skin = speaker.skin;
            }
            item.name.textContent = speaker.name;
            const speaking = speaker.key === "self" || this.client.voice.isSpeaking(speaker.uuid);
            item.element.classList.toggle("svcSpeakerSpeaking", speaking);
            item.element.setAttribute("aria-label", speaking ? `${speaker.name}: ${SvgLang.string("speakerTalking") || "speaking"}` : speaker.name);
        }
    }
}
