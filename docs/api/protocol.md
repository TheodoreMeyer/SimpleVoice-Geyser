---
title: Websocket Protocol
layout: projects
project: simplevoicegeyser
---

# Protocol Reference

This page documents the websocket client/server packet flow, from 0.1.3 on. It covers the browser web UI and the native Android app (Svg-App) protocol used by Simple Voice Geyser, not the internal Simple Voice Chat protocol.

## Connection

A client signs in over HTTP first and then opens the websocket with the ticket it received. Both endpoints are relative to the loaded web UI path:

```text
http[s]://host[:port]/auth
ws[s]://host[:port]/ws
```

When the web UI is served from a subpath, both URLs are resolved relative to that subpath.

Examples:

| Web UI URL                   | Login URL                      | Websocket URL                |
|------------------------------|--------------------------------|------------------------------|
| `https://voice.example.com/` | `https://voice.example.com/auth` | `wss://voice.example.com/ws` |
| `https://example.com/svg/`   | `https://example.com/svg/auth` | `wss://example.com/svg/ws`   |

Use `wss://` and `https://` for public deployments. Browsers may restrict microphone access on insecure contexts.

A reverse proxy in front of the plugin must forward the `Sec-WebSocket-Protocol` header in both directions, or every connection fails.

## Message Types

The protocol uses two websocket message classes:

| Direction        | Message class | Purpose                                            |
|------------------|---------------|----------------------------------------------------|
| Client to server | JSON text     | Capabilities, chat, groups                         |
| Server to client | JSON text     | Status, errors, chat, capabilities acknowledgement |
| Client to server | Binary        | Microphone audio                                   |
| Server to client | Binary        | Opus audio in the framed packet format             |

## Login

The browser web UI and Android app both collect:

| Field      | Meaning                                                  |
|------------|----------------------------------------------------------|
| `username` | Bedrock username or server-recognized player name        |
| `password` | Voice password configured through `/svg pswd [password]` |

The password only ever travels in the body of `POST /auth`. The websocket carries a short-lived ticket instead, so the password never appears in a websocket handshake and the join packet no longer exists.

### POST /auth

```json
{
  "username": "PlayerName",
  "password": "password-value",
  "clientType": {
    "type": "Web",
    "serverVersion": "<SvgCore.VERSION>",
    "serverBuild": "<SvgCore.BUILD_ID>"
  }
}
```

Browser assets are served by the plugin build, so web logins identify the built-in client and include the generated build id. Native Android app releases are independent from plugin commit hashes, so Svg-App logins target the project/server version instead and omit `serverBuild`:

```json
{
  "type": "Svg-App",
  "serverVersion": "<SvgCore.VERSION>"
}
```

Responses are JSON with `Cache-Control: no-store`:

| Status | Body                                  | Meaning                                                                        |
|--------|---------------------------------------|--------------------------------------------------------------------------------|
| `200`  | `{"ok": true, "ticket": "..."}`       | Credentials accepted. The ticket is valid for 60 seconds and works once.       |
| `401`  | `{"ok": false, "message": "..."}`     | Unknown user, wrong password, or the account is locked after repeated failures. |
| `400`  | `{"ok": false, "message": "..."}`     | Malformed body, or `clientType` is missing or not an object.                   |
| `413`  | `{"ok": false, "message": "..."}`     | Body larger than 4 KiB.                                                        |

An unknown user and a wrong password return the same message. Failures are counted per username and lock the account for the configured duration.

### Token login

`GET /svg-web-config.json` reports `"authType"` as `password`, `token` or `both`. In `token` mode `/auth` ignores `password` and needs no `username`. In `both` mode it accepts a password with a username, or a `code` or `token` without one. The token fields are:

| Field   | Meaning                                                                                  |
|---------|------------------------------------------------------------------------------------------|
| `code`  | Eight-character one-time code from `/svg token new`. Valid 5 minutes, one use.            |
| `token` | Long-lived token returned by an earlier code login.                                       |

A successful login returns `"username"`, and a `code` login also returns `"token": "..."`, which the client stores and sends as `token` on later visits and reconnects. The server keeps only a digest of it. A token expires after `token-lifetime-days` (default 7) or when the player runs `/svg token revoke`. A wrong or expired code or token returns `401`.

### Opening the websocket

The ticket is offered as the second entry of the websocket subprotocol list. This is the only way a client authenticates, because browsers cannot set headers on a websocket:

```js
new WebSocket("wss://voice.example.com/ws", ["svg", ticket]);
```

The server accepts the upgrade only when the ticket is present, correctly signed, unexpired and unused. A missing, invalid, expired or reused ticket is answered with HTTP `403` before the handshake, and a browser then only sees close code `1006`. The server always answers with the fixed label `svg` and never echoes the ticket. A client that offers subprotocols fails the handshake if the response names none of them, so the label is required.

Behind a Velocity proxy the browser logs in to the proxy, and the proxy opens its own websocket to the backend with a separate ticket signed with `proxy.shared_secret`.

Login fields:

| Field                      | Meaning                                    | Validation                                           |
|----------------------------|--------------------------------------------|------------------------------------------------------|
| `clientType.type`          | Client family identifier.                  | Required string. Supported values: `Web`, `Svg-App`. |
| `clientType.serverVersion` | Project/server version targeted by client. | Required string for structured client logins.        |
| `clientType.serverBuild`   | Browser build id targeted by built-in Web. | Required for `Web`; optional for `Svg-App`.          |

`clientType` describes the client family. Release compatibility is controlled by `client.require-latest`: `true` requires the exact `major.minor.patch`; `false` accepts the same `major.minor` line. The build id is diagnostic identification and is not matched exactly.

### Client Type Filtering

Server owners can optionally block or allow client types:

```yaml
client:
  allowedTypes:
    isBlackList: true
    list: []
```

When `isBlackList` is `true`, listed client types are rejected. When `false`, only listed client types are accepted. The default blocks nothing.

Validation order after the websocket opens (the identity comes from the ticket):

| Condition                                            | Result                                                                    |
|------------------------------------------------------|---------------------------------------------------------------------------|
| Missing or blank `clientType.type`                   | Server sends an error and closes with `4005` / `invalid_client_info`.     |
| Unknown or config-blocked `clientType.type`          | Server sends an error and closes with `4005` / `unsupported_client_type`. |
| Web client has no `serverBuild` identifier           | Server sends an error and closes with `4008` / `update_required`.         |
| Client has a missing or incompatible `serverVersion` | Server sends an error and closes with `4008` / `update_required`.         |
| Player is not allowed to use the web voice bridge    | Server sends a fatal error and closes with `4004` / `auth_rejected`.      |
| Player is not online yet                             | Server sends a waiting status and waits up to `client.vctimeout` seconds. |
| Successful authentication                            | Server creates the voice bridge connection and sends a status message.    |

The server stores validated client identity for diagnostics, but it must not log passwords or tickets.

Successful join response:

```json
{
  "type": "status",
  "message": "Connected as PlayerName.",
  "fatal": false
}
```

The client reports session version/build and feature capabilities in a capabilities packet.

## Capability Packet

The capability packet reports the client's target server build and feature support. It does not select audio implementations.

Client to server:

```json
{
  "type": "capabilities",
  "serverVersion": "0.2.0",
  "serverBuild": "a1b2c3d",
  "audio": {
    "opusMic": true,
    "supportsOpusDecoder": true,
    "supportsSenderUuid": true,
    "secureContext": true,
    "decoder": {
      "opusWasm": true,
      "webCodecs": false,
      "wasmError": null,
      "webCodecsError": "disabled_by_policy_wasm_only"
    }
  }
}
```

Notes:

| Field                       | Meaning                                                                  |
|-----------------------------|--------------------------------------------------------------------------|
| `serverVersion`             | Release version the client was built against.                            |
| `serverBuild`               | Git/build identifier the client was built against; not compared exactly. |
| `audio.opusMic`             | Client can encode microphone audio as Opus. Required.                    |
| `audio.supportsOpusDecoder` | Client can decode server-to-client Opus. Required.                       |
| `audio.supportsSenderUuid`  | Client can parse the sender UUID included in framed audio. Required.     |
| `audio.secureContext`       | Browser secure-context state.                                            |
| `audio.decoder.opusWasm`    | Browser WASM Opus decoder readiness.                                     |
| `audio.decoder.webCodecs`   | Other decoder implementation availability.                               |

Server acknowledgement:

```json
{
  "type": "capabilities_ack"
}
```

Missing required Opus capabilities reject the session. There is no codec or transport fallback.

## Chat Packet

Requires `client.web-chat-enabled` (default `true`). When disabled, web→game and game→web chat are both off.

Client to server:

```json
{
  "type": "chat",
  "message": "Hello from web chat"
}
```

Server behavior:

| Condition                                    | Result                                                                       |
|----------------------------------------------|------------------------------------------------------------------------------|
| `web-chat-enabled` is false                  | Server sends an error.                                                       |
| Client is not authenticated                  | Server sends an error.                                                       |
| Message contains unsupported characters only | Server sends an error.                                                       |
| Message is valid                             | Server forwards sanitized chat into Minecraft as `[Web Chat]: …`.            |

The web client shows a local `[You] …` line. Other authenticated web clients receive the Minecraft chat mirror (below) after the message enters the game.

### Server → client chat (Minecraft mirror)

Public in-game chat is pushed to authenticated web clients:

```json
{
  "type": "chat",
  "message": "<PlayerName> hello everyone",
  "fatal": false
}
```

| Source                                     | Behavior                                                |
|--------------------------------------------|---------------------------------------------------------|
| Player chats in Minecraft                  | All web clients get `<Name> message`.                   |
| Web client sends chat                      | Peers get `<Name> message`; sender keeps local `[You]`. |
| Cancelled chat events (mute plugins, etc.) | Not mirrored.                                           |

Whispers / private messages / commands are not mirrored.

## Server Status And Error Packets

Server text packets use this shape:

```json
{
  "type": "status",
  "message": "Human-readable message",
  "fatal": false
}
```

Supported text packet `type` values:

| Type               | Meaning                                   |
|--------------------|-------------------------------------------|
| `status`           | Normal state update.                      |
| `error`            | Recoverable or fatal error message.       |
| `chat`             | Chat message delivered to the web client. |
| `generic`          | Non-specific informational message.       |
| `capabilities_ack` | Required session capabilities accepted.   |

When `fatal` is `true`, the browser stops reconnecting automatically.

## Close Codes

|   Code | Meaning                                 |
|-------:|-----------------------------------------|
| `1001` | Generic close.                          |
| `4001` | Session replaced by another connection. |
| `4002` | Timeout close.                          |
| `4003` | Player left the game.                   |
| `4004` | Fatal error.                            |
| `4005` | Packet error.                           |
| `4006` | Server shutdown.                        |
| `4007` | Closed session.                         |
| `4008` | Outdated client.                        |

Known close reasons used by compatibility validation:

| Code   | Reason                       | Meaning                                                   |
|--------|------------------------------|-----------------------------------------------------------|
| `4005` | `invalid_client_info`        | Client type metadata is malformed or incomplete.          |
| `4005` | `unsupported_client_type`    | The client type is unknown or blocked by config.          |
| `4008` | `update_required`            | Client targets an incompatible server release.            |

## Client To Server Audio

After the capability acknowledgement, each client binary frame contains one raw Opus packet (48 kHz, mono, 20 ms). No PCM encoding is accepted.

## Server To Client Audio

Server-to-client audio uses one framed Opus format. Multibyte fields are little-endian.

| Field        |     Size | Description                                |
|--------------|---------:|--------------------------------------------|
| `magic`      |  2 bytes | ASCII `SV`                                 |
| `version`    |   1 byte | `2`                                        |
| `flags`      |   1 byte | Packet flags                               |
| `sequence`   |  4 bytes | Packet sequence number                     |
| `panQ15`     |  2 bytes | Signed Q15 pan metadata, `-1.0` to `1.0`   |
| `gainQ15`    |  2 bytes | Unsigned Q15 gain metadata, `0.0` to `1.0` |
| `sampleRate` |  2 bytes | Sample rate, normally `48000`              |
| `channels`   |   1 byte | Source channel count                       |
| `codec`      |   1 byte | `1=opus`                                   |
| `payloadLen` |  4 bytes | Codec payload length                       |
| `senderUUID` | 16 bytes | Optional; when `FLAG_HAS_SENDER` is set    |
| `payload`    | variable | Codec payload                              |

Known flag values:

| Flag                       |  Value | Meaning                                          |
|----------------------------|-------:|--------------------------------------------------|
| `FLAG_STATIC_PACKET`       | `0x01` | Source packet is static/non-positional.          |
| `FLAG_DISTANCE_ATTENUATED` | `0x02` | Server calculated distance attenuation metadata. |
| `FLAG_HAS_PAN`             | `0x04` | Frame includes pan metadata.                     |
| `FLAG_HAS_SENDER`          | `0x08` | 16-byte big-endian sender UUID follows header.   |

The browser decodes the Opus payload, applies pan/gain, then applies per-player receive volume before enqueueing PCM into the speaker worklet.

### Server To Client `voice_players`

After authentication and whenever a Minecraft player joins or leaves, the server pushes:

```json
{
  "type": "voice_players",
  "players": [
    { "uuid": "…", "name": "…" }
  ]
}
```

Each websocket client receives a roster that excludes its own UUID. The web UI uses this list (plus recently heard UUIDs from audio frames) for the Adjust Volumes panel.

### Server To Client `groups`

After authentication and whenever groups change (create/remove/join/leave), the server pushes a personalized list:

```json
{
  "type": "groups",
  "groups": [
    { "name": "Party", "type": "OPEN", "hasPassword": true }
  ],
  "current": "Party"
}
```

| Field                                | Meaning                                             |
|--------------------------------------|-----------------------------------------------------|
| `groups[].name`                      | SVC group name                                      |
| `groups[].type`                      | `OPEN`, `NORMAL`, or `ISOLATED`                     |
| `groups[].hasPassword`               | Whether a password is required (secret never sent)  |
| `current`                            | Joined group name for this player, or `null`        |
| `currentType` / `currentHasPassword` | Metadata for the joined group                       |
| `members`                            | Online players in `current`: `{ uuid, name, self }` |

### Client To Server `join_group` / `leave_group` / `create_group`

```json
{ "type": "join_group", "name": "Party", "password": "optional" }
```

```json
{ "type": "leave_group" }
```

```json
{ "type": "create_group", "name": "Party", "password": "optional", "groupType": "isolated" }
```

`join_group` / `leave_group` require `svg.vc.group.join`. `create_group` requires `svg.vc.group.create`. Optional `groupType` is `isolated`, `normal`, or `open` (default **`isolated`**).

Password is **join-only** (who may enter). It does **not** change audio isolation — that is entirely `groupType`:

| `groupType`          | Nearby outsiders hear members? | Members hear nearby outsiders? |
|----------------------|--------------------------------|--------------------------------|
| `isolated` (default) | No                             | No                             |
| `normal`             | No                             | Yes                            |
| `open`               | Yes (party line)               | Yes                            |

Empty `password` = no join lock; a non-empty password requires the password to join. Failures return a normal `error` status message; success is followed by an updated `groups` push (after the creator has joined, so `current` matches the new group).

## Compatibility Rules

| Client/server state                                          | Expected behavior                                             |
|--------------------------------------------------------------|---------------------------------------------------------------|
| `require-latest=true`                                        | Exact `major.minor.patch`; Git hash does not need to match.   |
| `require-latest=false`                                       | Same `major.minor`; patch and Git build may differ.           |
| Missing Opus microphone encoding or Opus decoding capability | Session is rejected; there is no fallback codec or transport. |
| Unknown client type or missing session identity              | Session is rejected before joining.                           |

## Local Manual Testing Checklist

- Web login with a compatible `clientType.serverVersion` joins successfully regardless of Git hash.
- A websocket opened without a ticket, with a bad ticket, or with a ticket used twice is rejected with HTTP `403`.
- Client with incompatible release version is rejected with `4008` / `update_required`.
- Svg-App login with `clientType.type = "Svg-App"` and matching `serverVersion` joins without a browser build.
- Svg-App wrong password is answered with `401` by `/auth`.
- Client release mismatch receives `4008` / `update_required`.
- Malformed or old Android metadata is rejected by `/auth` or closed with `4005`.
- Client type blacklist and whitelist modes reject the expected client types before joining.
- Authenticated Svg-App client sends `capabilities` and receives `capabilities_ack`.
- Svg-App chat send/receive works after authentication.
- Client Opus capability report receives `capabilities_ack`; missing required capabilities are rejected.
- Both microphone and server-to-client binary audio use Opus.
