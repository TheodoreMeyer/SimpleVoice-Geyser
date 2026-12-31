---
title: Websocket Protocol
layout: projects
project: simplevoicegeyser
---

# WebSocket Packet Reference

Control messages are JSON text frames. The `type` field selects the packet. Audio uses binary frames;
see [Audio Transport]({% project_link api/audio-transport %}).

## Client → Server

{% dropdownStart capabilities %} **Direction:** Client → Server  
**Description:** Reports client build and required feature support after the WebSocket opens.

**Structure**
```json
{
  "type": "capabilities",
  "serverVersion": "0.2.0",
  "serverBuild": "build-id",
  "audio": {
    "opusMic": true,
    "supportsOpusDecoder": true,
    "supportsSenderUuid": true,
    "secureContext": true,
    "decoder": {
      "opusWasm": true,
      "webCodecs": false,
      "wasmError": null,
      "webCodecsError": null
    }
  }
}
```

**Fields**

| Field                          | Type           | Required | Meaning                                                                      |
|--------------------------------|----------------|----------|------------------------------------------------------------------------------|
| `type`                         | string         | Yes      | `capabilities`.                                                              |
| `serverVersion`                | string         | Yes      | Client-targeted release version.                                             |
| `serverBuild`                  | string         | Yes      | Client build identifier.                                                     |
| `audio`                        | object         | Yes      | Feature report.                                                              |
| `audio.opusMic`                | boolean        | No*      | Opus microphone encoding support.                                            |
| `audio.supportsOpusDecoder`    | boolean        | No*      | Opus decode support.                                                         |
| `audio.supportsSenderUuid`     | boolean        | No*      | Sender UUID frame support.                                                   |
| `audio.secureContext`          | boolean        | No       | Secure-context state; informational.                                         |
| `audio.decoder`                | object         | No       | Decoder detail; `opusWasm`, `webCodecs` booleans can satisfy decode support. |
| `audio.decoder.opusWasm`       | boolean        | No       | Opus WASM decoder support.                                                   |
| `audio.decoder.webCodecs`      | boolean        | No       | WebCodecs decoder support.                                                   |
| `audio.decoder.wasmError`      | string or null | No       | WASM probe failure reason, or null when no failure was reported.             |
| `audio.decoder.webCodecsError` | string or null | No       | WebCodecs probe failure reason, or null when no failure was reported.        |

*The audio object is required; at least one supported decoder indicator and the microphone and sender UUID flags must be
true. Build/version must match the join identity. Valid reports receive `capabilities_ack`; duplicates or invalid
reports receive `error` (some invalid reports close the session). Secure context is not enforced. See audio details
in [Audio Transport]({% project_link api/audio-transport %}).
{% dropdownEnd %}

{% dropdownStart chat %} **Direction:** Client → Server  
**Description:** Sends a chat line to Minecraft and other connected web clients.

**Structure**
```json
{
  "type": "chat",
  "message": "Hello everyone"
}
```

**Fields**

| Field     | Type   | Required | Meaning                                                    |
|-----------|--------|----------|------------------------------------------------------------|
| `type`    | string | Yes      | `chat`.                                                    |
| `message` | string | Yes      | Text to sanitize and forward; omitted values become empty. |

**Behavior:** Requires `client.web-chat-enabled` and an authenticated session. Empty/unsupported sanitized content
returns an error. In-game clients send into Minecraft with the `[Web Chat]: ` prefix; clients not yet in-game receive a
status and the message is broadcast. Chat failures return a nonfatal error.
{% dropdownEnd %}

{% dropdownStart join_group %} **Direction:** Client → Server  
**Description:** Joins an existing voice group.

**Structure**
```json
{
  "type": "join_group",
  "name": "Party",
  "password": "optional group password"
}
```

**Fields**

| Field      | Type   | Required | Meaning                                                               |
|------------|--------|----------|-----------------------------------------------------------------------|
| `type`     | string | Yes      | `join_group`.                                                         |
| `name`     | string | Yes      | Group name, trimmed and nonempty.                                     |
| `password` | string | No       | Group password; empty is treated as absent. Never returned by server. |

**Behavior:** Requires authenticated in-game player and `svg.vc.group.join` (or broader `svg.vc.group` as enforced by
group manager). Failed attempts return an error and refresh `groups`; repeated password failures are rate limited.
{% dropdownEnd %}

{% dropdownStart leave_group %} **Direction:** Client → Server  
**Description:** Leaves the current voice group.

**Structure**

```json
{
  "type": "leave_group"
}
```

**Fields**

| Field  | Type   | Required | Meaning        |
|--------|--------|----------|----------------|
| `type` | string | Yes      | `leave_group`. |

**Behavior:** Requires authenticated in-game player and `svg.vc.group.join` or `svg.vc.group`. Successful changes send
status and an updated `groups` packet.
{% dropdownEnd %}

{% dropdownStart create_group %} **Direction:** Client → Server  
**Description:** Creates and joins a voice group.

**Structure**

```json
{
  "type": "create_group",
  "name": "Party",
  "password": "optional",
  "groupType": "isolated"
}
```

**Fields**

| Field       | Type   | Required | Meaning                                                  |
|-------------|--------|----------|----------------------------------------------------------|
| `type`      | string | Yes      | `create_group`.                                          |
| `name`      | string | Yes      | Trimmed name, maximum 32 characters.                     |
| `password`  | string | No       | Optional group password; empty means none.               |
| `groupType` | string | No       | `isolated`, `normal`, or `open`; defaults to `isolated`. |

**Behavior:** Requires authenticated in-game player and `svg.vc.group.create`. Creation failure returns an error and
refreshed group list; success sends status and `groups`.
{% dropdownEnd %}

## Server → Client

{% dropdownStart status %} **Direction:** Server → Client  
**Description:** Nonfatal connection or operation status.

**Structure**
```json
{
  "type": "status",
  "message": "Connected as Alex.",
  "fatal": false,
  "uuid": "00000000-0000-0000-0000-000000000001",
  "username": "Alex"
}
```

**Fields:**

| Field                 | Type    | Required | Meaning                                                                |
|-----------------------|---------|----------|------------------------------------------------------------------------|
| `type`                | string  | Yes      | `status`.                                                              |
| `message`             | string  | Yes      | Human-readable status message.                                         |
| `fatal`               | boolean | Yes      | Normally false.                                                        |
| `uuid`                | string  | No       | Player UUID included in successful connection status.                  |
| `username`            | string  | No       | Player name included in successful connection status.                  |
| `waitingForMinecraft` | boolean | No       | `true` while waiting for the player/voice chat; omitted otherwise.     |
| `joinTimeoutSeconds`  | integer | No       | Positive timeout countdown hint; only sent with `waitingForMinecraft`. |

{% dropdownEnd %}

{% dropdownStart error %} **Direction:** Server → Client  
**Description:** Reports an operation or session error.

**Structure**

```json
{
  "type": "error",
  "message": "Request rejected",
  "fatal": false,
  "waitingForMinecraft": true,
  "joinTimeoutSeconds": 30
}
```

**Fields:**

| Field                 | Type    | Required | Meaning                                                                     |
|-----------------------|---------|----------|-----------------------------------------------------------------------------|
| `type`                | string  | Yes      | `error`.                                                                    |
| `message`             | string  | Yes      | Human-readable error message.                                               |
| `fatal`               | boolean | Yes      | Indicates whether the client should stop automatic reconnect.               |
| `waitingForMinecraft` | boolean | No       | Present as `true` when waiting for Minecraft/voice chat; otherwise omitted. |
| `joinTimeoutSeconds`  | integer | No       | Positive wait timeout; conditionally present with `waitingForMinecraft`.    |

Fatal errors commonly precede a close.
{% dropdownEnd %}

{% dropdownStart generic %} **Direction:** Server → Client  
**Description:** Generic informational text message.

**Structure**

```json
{
  "type": "generic",
  "message": "Information",
  "fatal": false
}
```

**Fields:**

| Field     | Type    | Required | Meaning                               |
|-----------|---------|----------|---------------------------------------|
| `type`    | string  | Yes      | `generic`.                            |
| `message` | string  | Yes      | Human-readable informational message. |
| `fatal`   | boolean | Yes      | Normally false.                       |

{% dropdownEnd %}

{% dropdownStart chat %} **Direction:** Server → Client  
**Description:** Delivers mirrored public chat.

**Structure**

```json
{
  "type": "chat",
  "message": "<PlayerName> hello",
  "fatal": false,
  "html": "<span>safe formatted text</span>"
}
```

**Fields**

| Field     | Type    | Required | Meaning                                 |
|-----------|---------|----------|-----------------------------------------|
| `type`    | string  | Yes      | `chat`.                                 |
| `message` | string  | Yes      | Plain text chat line.                   |
| `fatal`   | boolean | Yes      | Always false.                           |
| `html`    | string  | No       | Optional safe formatted display markup. |

Public, noncancelled game chat is mirrored. Private messages, whispers, and commands are not. Chat sent by a web client
may be shown locally by the sender; peer clients receive the game mirror.
{% dropdownEnd %}

{% dropdownStart capabilities_ack %} **Direction:** Server → Client  
**Description:** Acknowledges an accepted capabilities report.

**Structure**

```json
{
  "type": "capabilities_ack"
}
```

**Fields:**

| Field  | Type   | Required | Meaning             |
|--------|--------|----------|---------------------|
| `type` | string | Yes      | `capabilities_ack`. |

{% dropdownEnd %}

{% dropdownStart voice_players %} **Direction:** Server → Client  
**Description:** Personalized online player roster, refreshed on roster, skin, or proximity changes.

**Structure**
```json
{
  "type": "voice_players",
  "players": [
    {
      "uuid": "00000000-0000-0000-0000-000000000001",
      "name": "Alex",
      "skin": "a1b2c3d4",
      "nearby": true
    }
  ],
  "selfSkin": "e5f6a7b8"
}
```

**Fields**

| Field              | Type    | Required | Meaning                                              |
|--------------------|---------|----------|------------------------------------------------------|
| `type`             | string  | Yes      | `voice_players`.                                     |
| `players`          | array   | Yes      | Online players excluding the recipient's own UUID.   |
| `players[]`        | object  | Yes      | One online player entry.                             |
| `players[].uuid`   | string  | Yes      | Player UUID.                                         |
| `players[].name`   | string  | Yes      | Player name.                                         |
| `players[].skin`   | string  | No       | Player's skin texture ID, when available.            |
| `players[].nearby` | boolean | No       | Recipient-specific proximity estimate, when known.    |
| `selfSkin`         | string  | No       | Recipient's skin texture ID, when available.         |

**Behavior:** Each packet replaces the previous roster and its skin and proximity metadata. An omitted `skin` or
`selfSkin` means the texture is unavailable; clear the previous texture and use a fallback. An omitted `nearby`
means proximity is unknown, not false. Existing clients can ignore these optional fields.

`nearby` is true only when the player is connected to voice chat, is in the same world, and is within the server's
default voice chat distance of the recipient. False means one or more of these conditions is not met. This is an
estimate, not an audibility or speaking indicator: groups, whispering, or other plugins can affect who is heard.
The server periodically checks proximity and sends an updated snapshot when it changes. Skin metadata can become
available or change after connection; the server sends updated roster and group snapshots when it changes.

Skin values are texture IDs, not player names, UUIDs, or URLs. Clients should accept only 1–64 hexadecimal characters,
then construct `https://textures.minecraft.net/texture/<skin>` using that fixed host. Use a fallback for missing,
invalid, or failed textures. Requests to the texture host disclose the client's IP address to that host.

{% dropdownEnd %}

{% dropdownStart groups %} **Direction:** Server → Client  
**Description:** Sends available groups and recipient-specific membership, after authentication and group changes.

**Structure**
```json
{
  "type": "groups",
  "groups": [
    {
      "name": "Party",
      "type": "OPEN",
      "hasPassword": true
    }
  ],
  "current": "Party",
  "members": [
    {
      "uuid": "00000000-0000-0000-0000-000000000001",
      "name": "Alex",
      "skin": "a1b2c3d4",
      "self": true
    }
  ],
  "currentType": "OPEN",
  "currentHasPassword": true
}
```

**Fields**

| Field                  | Type           | Required | Meaning                                                                              |
|------------------------|----------------|----------|--------------------------------------------------------------------------------------|
| `type`                 | string         | Yes      | `groups`.                                                                            |
| `groups`               | array          | Yes      | Available groups.                                                                    |
| `groups[]`             | object         | Yes      | One available group entry.                                                           |
| `groups[].name`        | string         | Yes      | Group name.                                                                          |
| `groups[].type`        | string         | Yes      | `OPEN`, `NORMAL`, `ISOLATED`.                                                        |
| `groups[].hasPassword` | boolean        | Yes      | Whether joining requires a password; password itself is never sent.                  |
| `current`              | string or null | Yes      | Current group name, or null.                                                         |
| `members`              | array          | Yes      | Members of current group, empty when none.                                           |
| `members[]`            | object         | Yes      | One member of the current group.                                                     |
| `members[].uuid`       | string         | Yes      | Member UUID.                                                                         |
| `members[].name`       | string         | Yes      | Member name.                                                                         |
| `members[].skin`       | string         | No       | Member's skin texture ID, when available; same format as `players[].skin`.           |
| `members[].self`       | boolean        | Yes      | True when this entry is the recipient.                                               |
| `currentType`          | string or null | Yes      | Current group's type (`OPEN`, `NORMAL`, `ISOLATED`), or null with no current group.  |
| `currentHasPassword`   | boolean        | Yes      | Whether the current group requires a password; false when there is no current group. |

Each `groups` packet replaces the previous membership and skin metadata. An omitted member `skin` clears any previous
texture for that member; use the same validation and fallback behavior described for `voice_players`.

{% dropdownEnd %}

Unknown packet types produce a nonfatal `error`.

Control disconnect codes include:

- `4001` replaced session,
- `4002` timeout,
- `4003` player left,
- `4004` fatal error,
- `4005` packet error,
- `4006` server shutdown,
- `4007` closed session,
- `4008` outdated client.

Compatibility closes include

- `4005` `invalid_client_info` / `unsupported_client_type`
- `4008` `update_required`.

**Looking for the audio protocol?**

Audio uses a separate binary transport rather than the regular JSON packet protocol. See
the [Audio Transport documentation]({% project_link api/audio-transport %}) for the complete breakdown.
