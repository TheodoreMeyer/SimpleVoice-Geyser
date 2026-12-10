# SVG web protocol library (`web/lib`)

UI-independent SimpleVoice-Geyser browser client: WebSocket protocol, audio capture/playback, and a small event bus for custom frontends.

The default UI shipped with the plugin lives in [`../def`](../def).

## Minimal custom UI

```html
<script type="module">
  import { SvgClient, Event, CallableEvent } from "/lib/js/client.js";

  const client = new SvgClient({ chat: { /* optional chat DOM bits */ } });
  client.registerEvent(Event.LEAVE_VC, () => console.log("left voice"));
  client.registerEvent(CallableEvent.ON_JOIN, (status) => console.log("joined", status));
  await client.start();
  // Then call client.webSocketController.connect(username, password, ...)
</script>
```

Events: see [`js/events.js`](js/events.js).
