---
title: Audio Protocol
layout: projects
project: simplevoicegeyser
---

# Audio Transport Reference

Audio is carried in binary WebSocket messages, separately from JSON control packets. The client reports audio support
in [`capabilities`]({% project_link api/protocol %}); the server requires Opus microphone, Opus decode, and sender UUID
support. There is no PCM fallback or alternate transport.

## Client → Server (Microphone Audio)

The browser captures microphone audio with browser noise suppression, echo cancellation, and automatic gain control
disabled. Captured audio is encoded as raw Opus at 48 kHz, mono, in 20 ms frames. Each binary WebSocket message contains
exactly one Opus packet; PCM is not accepted. If the client cannot encode Opus, it cannot satisfy required capabilities
and the server rejects the session. No fallback codec or transport exists.

The server drops pre-authentication binary frames and malformed Opus packets. Valid packets are passed to the
connection's audio sender and then into the Simple Voice Chat bridge.

## Server → Client (Voice Audio)

The server receives outgoing voice through the Simple Voice Chat API, processes listener-specific audio and spatial
metadata, and encodes the payload as Opus. Each binary message begins with the fixed 20-byte header below. Multi-byte
numeric fields are little-endian; the UUID bytes use big-endian UUID order.

| Field        |     Size | Description                |
|--------------|---------:|----------------------------|
| `magic`      |  2 bytes | ASCII `SV`                 |
| `version`    |   1 byte | Frame layout version `2`   |
| `flags`      |   1 byte | Packet flags               |
| `sequence`   |  4 bytes | Packet sequence number     |
| `panQ15`     |  2 bytes | Signed Q15 pan metadata    |
| `gainQ15`    |  2 bytes | Unsigned Q15 gain metadata |
| `sampleRate` |  2 bytes | Normally `48000`           |
| `channels`   |   1 byte | Opus source channel count  |
| `codec`      |   1 byte | `1` = Opus                 |
| `payloadLen` |  4 bytes | Codec payload length       |
| `senderUUID` | 16 bytes | Optional big-endian UUID   |
| `payload`    | Variable | Raw Opus packet            |

The header is exactly 20 bytes. When `FLAG_HAS_SENDER` is set, the 16-byte UUID is appended after the fixed header and
before the payload; otherwise it is omitted. `payloadLen` describes the payload bytes.

| Flag                       |  Value | Meaning                                          |
|----------------------------|-------:|--------------------------------------------------|
| `FLAG_STATIC_PACKET`       | `0x01` | Source packet is static/non-positional.          |
| `FLAG_DISTANCE_ATTENUATED` | `0x02` | Server calculated distance attenuation metadata. |
| `FLAG_HAS_PAN`             | `0x04` | Pan metadata is present.                         |
| `FLAG_HAS_SENDER`          | `0x08` | Sender UUID follows the fixed header.            |

Sequence numbers identify outgoing frames and advance as packets are produced; consumers should use them for
ordering/diagnostics. Pan is signed Q15 and gain unsigned Q15. The client decodes the Opus payload, applies pan and gain
spatial metadata plus per-player receive volume, then queues decoded PCM to the speaker worklet.
