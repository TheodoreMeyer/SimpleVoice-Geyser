# SVG web protocol library (`web/lib`)

UI-independent SimpleVoice-Geyser browser client: WebSocket protocol, audio capture/playback, and a public event API for custom frontends.

Gradle task `bundleWebAssets` (root) compiles this tree with **esbuild** into a single browser file **`svg.js`** (+ source map) shipped at jar `web/svg.js`. Audio worklets stay unbundled at `web/audio/microphone.js` and `web/audio/speaker.js`.

The default UI shipped with the plugin lives in [`../def`](../def) and loads `/svg.js` only (no deep imports into this folder).

## Minimal custom UI

```html
<script src="/svg.js"></script>
<script type="module">
  const { Event, CallableEvent } = SvgClient;

  const client = new SvgClient();
  client.registerEvent(Event.LEAVE_VC, () => console.log("left voice"));
  client.registerEvent(CallableEvent.ON_JOIN, (status) => console.log("joined", status));
  await client.start();
  client.connect(username, password, (status) => { /* … */ });
</script>
```

Public surface: `SvgClient` instance methods plus statics `Event`, `CallableEvent`, `Logger`, `DisconnectPolicy`, skin/volume/gamepad/handoff helpers. See `js/client.js` and `js/events.js`.
