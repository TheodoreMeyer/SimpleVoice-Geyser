---
title: Troubleshooting
layout: projects
project: simplevoicegeyser
---

# Troubleshooting

Find the message or symptom you see, then read the cause. Please look through the docs and earlier issues before opening
a new one on discord or GitHub.

## The voice page will not open

- Use the voice page's port, not the Minecraft port. The default is `8080`.
- Check that the port is open for **TCP** in your firewall and port forwarding, and that nothing else uses it.
- Check `server.bind-address`. `127.0.0.1` only allows the machine itself.
- The page is blank or the microphone is blocked: browsers need HTTPS. See [HTTPS and Reverse Proxies]({% project_link install/proxy %}).

## The server's voice page does not start

- The port is already in use by another program or another server. Pick another `server.port`. Two backends on one machine need different ports.

## Messages when signing in

- **"Access Denied: Invalid username or password."** The player has not set a password, or typed the name or password wrong. Bedrock players who join through Floodgate must include the prefix in their name (Floodgate's default is a dot), exactly as the server shows it.
- **The password is accepted but the connection is refused at once (the browser console shows a failed WebSocket, close code 1006).** The sign-in ticket was not accepted. It works once and expires after 60 seconds, so reload the page and sign in again. If it keeps happening, a reverse proxy is removing the `Sec-WebSocket-Protocol` header. See [HTTPS and Reverse Proxies]({% project_link install/proxy %}).
- **"Too many failed login attempts."** The player is locked out for a few minutes. See [Security]({% project_link install/security %}).
- **"Timeout: You didn't join the server in time."** The player is not in the game. Join the Minecraft server first, then sign in. The wait window is `client.vctimeout` seconds (default 60).
- **"Access Denied. You may have been banned from vc."** The player does not have the permission `svg.vc.join`. See [Commands]({% project_link commands %}).
- **"Access Denied: Please remove the Simple Voice Chat mod."** The player has the Simple Voice Chat mod installed. Players with the mod use it directly, not the voice page.
- **"Access Denied: You must be a Bedrock player to join!"** The server has `client.requireBedrock` turned on.
- **"Unsupported client type."** The server blocks that client. See [Configuration]({% project_link install/config %}).
- **"Update required" or "Outdated client."** Refresh the page. Wipe `plugins/<SimpleVoice-Geyser>/web/` if a stale override kept an old `BUILD_ID`. On a Velocity network the proxy and every backend must run the same version.
- **"This client must support the current Opus audio protocol."** The browser or app cannot provide a required Opus
  feature. Use a current Opus-capable client.
- **"Voice chat server unavailable."** Simple Voice Chat is not running properly on that server. Check its log.

## Connected, but there is a problem

- **Nobody can hear anyone, or the Java client shows the crossed-out speaker.** The Simple Voice Chat UDP port is closed. Open it for **UDP**. See [Installation]({% project_link install %}).
- **Players get disconnected after a while.** A connection with no voice traffic is closed after `client.idletimeout` minutes (2 by default, up to 10). On a Velocity network the proxy's limit is a fixed 2 minutes.
- **Leaving the Minecraft server ends the voice connection.** Join the server again, then sign in again.
- **Voice sounds buggy.** Make sure you have a good connection. If voice sounds **robotic or distorted** over a remote or WAN connection, see [Audio Transport]({% project_link api/audio-transport %}) and the audio settings in [Configuration]({% project_link install/config %}).
- **Voice only sounds bad when several people talk at once.** See [Audio Transport → Multi-talk]({% project_link api/audio-transport %}).
- **Background noise opens the mic, or quiet speech cuts out.** In Settings, move **Input Sensitivity** toward Less Sensitive for noisy rooms, or toward Sensitive for quiet mics. The mid default is tuned for typical rooms; preferences stay in browser `localStorage`.
- **The Svg-App shows its own message.** See the table in [Svg-App]({% project_link app %}).

## Web chat panel only shows AudioRX / WebSocket lines

- Wipe `plugins/<SimpleVoice-Geyser>/web/` and hard-refresh so the client logs inbound `type: "chat"` packets.
- Ensure `client.web-chat-enabled: true` in `config.yml`.
- Only **public** Minecraft chat is mirrored (not whispers/commands). Canceled chat (mute plugins) is skipped.

## People nearby hear my group (or I hear outsiders)

- A **password** only locks who may join. It does **not** mute nearby players.
- Audio isolation is the **group type** chosen when creating the group:
  - **Isolated** — only members hear each other (default on web create)
  - **Normal** — outsiders cannot hear you; you can still hear nearby non-members
  - **Open** — party line; nearby outsiders hear you too
- After create, the group menu title shows `(Isolated)` / `(Normal)` / `(Open)`. Wipe `plugins/.../web/` and hard-refresh if the type control / hint is missing.

## Several servers (Velocity)

See the troubleshooting list in [Velocity Proxy Setup]({% project_link velocity %}).

## Discord Server

Join our Discord server for help and discussion: [https://discord.gg/JAaErFqpyw](https://discord.gg/JAaErFqpyw)

## Opening an issue on Github

* Ensure all dependencies match supported versions
* Check server logs for startup errors
* Verify Geyser and Simple Voice Chat are functioning independently

If issues persist, open an issue on the GitHub repository with:

* server type (Paper / Fabric / Folia / Velocity, etc.)
* plugin versions
* logs
    * client console
    * Server logs
    * client chatbox
    * Optional: debug logs on server
    * PLEASE NOTE: DO NOT share private information like usernames, passwords, and others in logs.
