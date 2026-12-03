---
title: Audio Protocol
layout: projects
project: simplevoicegeyser
---

# Audio Protocol

The current protocol has one audio transport. Microphone packets and server-to-client audio payloads use Opus. Clients must report Opus microphone encoding and Opus decoding support; the server rejects a session that lacks either capability.

## Session capabilities

After joining, a client reports the server release and build it targets, plus feature support:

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
    "decoder": {"opusWasm": true, "webCodecs": false}
  }
}
```

The server acknowledges a valid report with `{"type":"capabilities_ack"}`. Capabilities describe support; they do not select a codec or transport.

## Microphone audio

Each binary client-to-server message is one raw Opus packet (48 kHz, mono, 20 ms). PCM and codec fallback are not supported.

## Server-to-client audio

Server-to-client messages use an `SV` binary frame with a 20-byte little-endian header. The header is followed by an optional sender UUID and an Opus payload.

| Field        |     Size | Description                                              |
|--------------|---------:|----------------------------------------------------------|
| `magic`      |  2 bytes | ASCII `SV`                                               |
| `version`    |   1 byte | Frame layout version `2`                                 |
| `flags`      |   1 byte | Packet flags                                             |
| `sequence`   |  4 bytes | Packet sequence number                                   |
| `panQ15`     |  2 bytes | Signed pan from -1 to 1                                  |
| `gainQ15`    |  2 bytes | Unsigned gain from 0 to 1                                |
| `sampleRate` |  2 bytes | Normally `48000`                                         |
| `channels`   |   1 byte | Opus source channel count                                |
| `codec`      |   1 byte | `1` (Opus)                                               |
| `payloadLen` |  4 bytes | Opus payload length                                      |
| `senderUUID` | 16 bytes | Optional big-endian speaker UUID when flag `0x08` is set |
| `payload`    | variable | Raw Opus packet                                          |

Flags are `0x01` static packet, `0x02` distance attenuation metadata, `0x04` pan metadata, and `0x08` sender UUID. The browser decodes Opus, applies spatial metadata and per-player volume, then sends PCM to its speaker worklet.

## Browser microphone capture

The browser disables browser-side noise suppression, echo cancellation, and automatic gain control. It encodes 48 kHz mono capture as Opus. If Opus encoding is unavailable, microphone transmission is disabled and the session is rejected by capability validation.

See the [protocol reference]({% project_link api/protocol %}) for join, authentication, and control packet details.
