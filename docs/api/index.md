---
title: API
layout: projects
project: simplevoicegeyser
---

# SimpleVoice-Geyser API

SimpleVoice-Geyser (SVG) is primarily a WebSocket system, rather than a traditional API with many public endpoints.
Developers can connect their own clients when they have valid authentication information.

## Establishing a connection

1. Obtain the server's configured public address and web UI path.
2. Authenticate with `POST /auth` and receive a short-lived, one-use ticket.
3. Open `GET /ws` as a WebSocket upgrade, offering the ticket as the second `Sec-WebSocket-Protocol` value (for example,
   `svg` and the ticket).
4. Exchange JSON control packets and binary audio messages with the server.

The endpoints are relative to the web UI's configured path. For a UI hosted at `/voice/`, use `/voice/auth`,
`/voice/ws`, and `/voice/svg-web-config.json`.

| Endpoint                   | Purpose                                                      |
|----------------------------|--------------------------------------------------------------|
| `POST /auth`               | Password or token authentication; returns a one-time ticket. |
| `GET /ws`                  | WebSocket upgrade authenticated with the ticket subprotocol. |
| `GET /svg-web-config.json` | Public client configuration, including auth mode.            |

Reverse proxies must forward `Sec-WebSocket-Protocol` in both directions. Behind Velocity, authentication is handed off
through the proxy using its configured shared secret.

See the [Protocol Reference]({% project_link api/protocol %}) for JSON packets and [Audio Transport]({% project_link
api/audio-transport %}) for binary audio framing.
