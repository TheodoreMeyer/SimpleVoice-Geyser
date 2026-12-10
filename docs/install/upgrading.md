---
title: Upgrading
layout: projects
project: simplevoicegeyser
---

# Upgrading

This page documents version upgrade behavior and breaking changes.

---

## General Rules

- Upgrading to newer versions is supported unless stated otherwise
- Downgrading is **not supported**
- Always back up your server before upgrading
- Detailed per-release notes may also live under `docs/releases/<version>.md`

---

## Version-Specific Notes

### Upgrade to 0.2.0

- **Folia:** region-safe EntityScheduler messaging and spatial yaw cache; same Spigot jar (`folia-supported: true`). See [Compatibility]({% project_link install/compatibility %}).
- **Client version gate** uses `client.require-latest` (default `true`: exact major.minor.patch). Set `false` to accept any patch on the same major.minor line. Git build hashes identify builds and are not compared exactly.
- **`/svg reload`** restarts Jetty; players need `svg.admin` (default op). Connected web clients are disconnected.
- **Web UI:** SVC-style hub / Settings / Groups / volumes. Extracted layout is flattened: `web/index.html`, UI under `web/js|css|images`, library as `web/svg.js` (+ map) and worklets under `web/audio/` (no `web/def/` or `web/lib/` in the jar). **Wipe** `plugins/<SimpleVoice-Geyser>/web/` (Velocity proxy data dir, or Fabric `config/.../web/`) after upgrade so old trees do not linger, then hard-refresh (`Ctrl+F5`).
- **Create Group** offers Isolated / Normal / Open (default Isolated). A password only locks who may join — it does not mute nearby players.
- **Pending join:** after a valid web password, the server waits up to `client.vctimeout` seconds (default 60) for the player to appear in Minecraft. Floodgate usernames use Floodgate’s configured prefix (not a hardcoded `.`).
- **Web branding** via `client.web.*` (`default-language`, `server-name`, `tagline`, `default-theme` default **light**),
  served at `/svg-web-config.json`.
- **Config backups** move to `backups/configs/` (rotates to `config.backups.max-files`, default 6). Legacy root `config-*.yml.bak` files are migrated on the next backup.
- **Velocity:** use matching Svg-Velocity + backend versions. Proxy join wait and web-config endpoints align with
  backend behavior — see [Velocity Proxy Setup]({% project_link velocity %}).

Upgrade steps:

1. Stop the server (and Velocity if used).
2. Back up `config.yml` / `config.json` and any customized `web/` folder.
3. Replace the plugin JAR(s) with **0.2.0** (proxy + every backend on a network).
4. Delete `plugins/<SimpleVoice-Geyser>/web/` if you use overrides (or want a clean extract).
5. Start the server; let new config keys merge.
6. Hard-refresh the browser (`Ctrl+F5`). Clear reverse-proxy caches for `/js/` if needed.

---

### Upgrade to 0.1.5

- No password reset is needed. Passwords from 0.1.4 keep working.
- New options are added to your config automatically when the server starts, and a backup of the old file is kept. The proxy section may be added when upgrading.
- The Velocity proxy plugin is new and optional. See [Velocity Proxy Setup]({% project_link velocity %}).
- If you run a Velocity proxy, use the same version on the proxy and on every backend.
- Svg-App 1.1.0 works with 0.1.3, 0.1.4 and 0.1.5 servers. See [Svg-App]({% project_link app %}).

### Upgrade to 0.0.3-DEV

- Password storage behavior changed
- Passwords are no longer persisted in plaintext
- Users must reset passwords after upgrading

#### Impact

- Existing users will lose access until passwords are reconfigured
- Improves overall security

### Upgrade to 0.1.1

- Password storage behavior changed
- Users must reset passwords after upgrading

#### Impact

- Existing users will lose access until passwords are reconfigured
- This removes redundancy and increases performance.

---

## Best Practices

- Test upgrades in a staging environment
- Read changelogs before updating
- Avoid upgrading production servers blindly

---

## DEV Builds

- `-DEV` versions are experimental
- Expect breaking changes
- Not recommended for production use
