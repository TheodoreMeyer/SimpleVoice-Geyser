---
title: Web Override
layout: projects
project: simplevoicegeyser
---

# Web Asset Overrides

Simple Voice Geyser ships the voice web client inside the plugin JAR as a **flattened** `web/` tree:

* `index.html`, `css/`, `js/`, `images/`, `manifest.json` — default UI (built from repo `web/def/`)
* `svg.js` (+ `svg.js.map`) — bundled protocol/audio library (from repo `web/lib/` via esbuild)
* `audio/microphone.js`, `audio/speaker.js` — AudioWorklets (unbundled)

Source layout in the repo remains `web/lib` (library) + `web/def` (default UI). See `web/lib/README.md` for the public `SvgClient` API.

These files are extracted to:

```text
plugins/SimpleVoice-Geyser/web/
```

On Fabric the folder is `config/SimpleVoice-Geyser/web/`. Edit files there to customize the UI. **Wipe this folder after upgrades** so stale `def/` + `lib/` trees (or old `index.html`) do not linger.

> If your network uses the Velocity proxy, players load the voice page from the proxy, which serves only the files bundled in its own jar. Changes to a backend's `web` folder do not apply to them.

## `index.html` map (where to edit)

| Region                            | What it is                                                     |
|-----------------------------------|----------------------------------------------------------------|
| Alert overlay                     | Transient error/info banner                                    |
| Join section (`.joinSec`)         | Pre-connect hero, pending-join wait, username/password/devices |
| Connected screens (`.svcScreens`) | Hub, settings, groups, create/password, volumes, mic/speaker   |
| PTT fullscreen                    | Full-screen push-to-talk overlay                               |
| Skin sidebar                      | Connected player skin panel                                    |
| Footer / floating widgets         | Links, language picker, bug report                             |

Screens are toggled with `data-screen="…"`. JS binds controls through `data-svg="…"`.

### Useful `data-svg` keys

| Key | Role |
| --- | ---- |
| `form` / `form.username` / `form.password` / `form.join` / `form.status` | Join form |
| `audio.mic` / `audio.speaker` / `audio.mute` / `audio.mute-speaker` | Devices + mute |
| `audio.vad-energy` / `audio.vad-marker` / `audio.vad-slider` | Input sensitivity meter |
| `audio.gain-*` / `audio.master-*` | Mic gain + voice chat volume |
| `audio.volumes` / `audio.volumes-list` | Per-player volumes |
| `ptt.*` | Push-to-talk / activation |
| `ui.screens` / `ui.open-*` / `ui.groups-*` / `ui.create-group-*` | Screen navigation + groups |
| `chat.log` / `chat.input` / `chat.send` / `chat.show-timestamps` | In-page chat |

Prefer keeping those attributes when you restyle markup so the client keeps working.

## Automatic Updates

A `.versioning` file is used to decide if a local web file has been modified.

Example:

```text
plugins/
└── SimpleVoice-Geyser/
    └── web/
        ├── index.html
        ├── css/
        │   └── v2.css
        ├── js/
        └── .versioning
```

The `.versioning` file stores the SHA-256 hash of the last bundled version of each web file.

Note: It is not recommended to edit the `.versioning` file; it can mess up the updating process.

For example:

```properties
index.html=...
css/v2.css=...
```

The stored hash represents the version of the file that was last provided by the plugin JAR.

### Entry HTML build id

`index.html` is **not** force-replaced on every start. Like other assets, local edits are kept via `.versioning` hashing.

On startup the plugin only patches the embedded build markers (`window.BUILD_ID` and `<meta name="build-id">`) so they match the running jar. That avoids `update_required` loops after an upgrade without discarding your markup changes. Delete `index.html` (or wipe `web/`) if you want the full bundled file again.

## When a File Is Not Modified

Suppose version `0.1.3` contains:

```text
index.html = Version A
```

After installation:

```text
Local index.html = Version A
.versioning = hash(Version A)
```

Version `0.1.4` contains:

```text
index.html = Version B
```

Since the local file still matches the hash stored in `.versioning`, Svg knows that the file was not modified locally.

The file is automatically updated:

```text
Version A → Version B
```

The `.versioning` file is then updated to contain:

```text
hash(Version B)
```

## When a File Has Been Modified

Suppose version `0.1.3` contains:

```text
index.html = Version A
```

The user modifies the local file:

```text
Local index.html = User Modified Version
.versioning = hash(Version A)
```

Version `0.1.4` contains a new version:

```text
JAR index.html = Version B
```

Because the local file doesn't match the hash stored in `.versioning`, Svg decides the file has been modified locally.

The local file is preserved and is **not overwritten** (except entry HTML noted above).

A warning is printed to the console:

```text
The following web files have been locally modified and will not be
automatically updated during plugin upgrades.
```

If the bundled version has also changed, the file is additionally reported as being based on an older bundled version. This means that the locally modified file may not contain changes introduced in the current plugin release.

## Restoring the Bundled Version

To restore the current version of a web file bundled with Simple Voice Geyser:

1. Stop the server.
2. Delete the modified local web file (or the whole `web/` folder to reset everything).
3. Start the server again.

For example:

```text
plugins/SimpleVoice-Geyser/web/index.html
```

After the file is deleted, Simple Voice Geyser extracts the current version from the plugin JAR during startup.

## Summary

| Local file state    | Plugin bundled file changed | Result                                     |
| ------------------- | --------------------------- | ------------------------------------------ |
| File does not exist | Any                         | Extract bundled file                       |
| File unchanged      | No                          | Keep existing file                         |
| File unchanged      | Yes                         | Automatically update file                  |
| File modified       | No                          | Preserve local file                        |
| File modified       | Yes                         | Preserve file and warn that it is outdated |

Except for entry HTML that always refreshes for build-id purposes, the system does not automatically overwrite a locally modified web file.
