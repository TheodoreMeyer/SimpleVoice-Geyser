# Agents.md

Working notes and restrictions for AI coding agents (Claude, Cursor, Codex, Gemini, etc.) operating in this repository: what this project is and how it is built.

**[CONTRIBUTING.md](https://github.com/TheodoreMeyer/SimpleVoice-Geyser/blob/master/CONTRIBUTING.md)** is the authoritative source for contribution guidelines. 
It carries basic guidelines, processes, and the AI (Artificial Intelligence) policy. Read it before your first Pull Request (PR). It is also linked in the 
PR template. Where this file disagrees with it, CONTRIBUTING.md wins and this file should be corrected to match it.

## What this repository is
This repository contains the source code for SimpleVoice-Geyser - a plugin and mod for Minecraft servers extending [SimpleVoiceChat](https://modrinth.com/plugin/simple-voice-chat/) to
allow clients to join the Svc voice chat server without needing to install the mod. It allows both Java clients and Bedrock clients (that use [GeyserMc](https://geysermc.org/)) to 
join the voice chat server through a web server. It does not replace SimpleVoiceChat, but instead utilizes its API to allow clients to connect.

### Branches
- `master` - the main branch, which contains the latest release and stable code of the Project.
- `dev` - the development branch, which contains the latest code changes and features that are being worked on:
     - This branch is not guaranteed to be stable, and may contain bugs or incomplete features.
     - All PRs should be made against this branch, unless they are hotfixes for the master branch (meaning the PR will receive its own release.)

There may or may not be other branches for specific features or bug fixes, but they are temporary and will be merged into dev or master when complete.

## Building and Testing the Project

### Building

The project is built using Gradle, and can be built using the command `./gradlew build` (Linux/Mac) or `gradlew build` (Windows) and outputs several jars files:
- `Svg-Core-<version>.jar` - the core library for the plugin and mod, which contains the main logic and API for the project.
- `Svg-Javadoc-<version>.jar` - the javadoc for the core library, which contains the documentation for the API.
- `Svg-Sources-<version>.jar` - the source code for the core library, which contains the source code for the API.
- `Svg-Fabric-<version>.jar` - the mod for Fabric servers, which contains the mod that allows clients to connect to the voice chat server.
- `Svg-Spigot-<version>.jar` - the plugin for Bukkit-based servers, which contains the plugin that allows clients to connect to the voice chat server.
- `Svg-Velocity-<version>.jar` - the plugin for Velocity servers, which contains a proxy server to forward connections to the relevant backend server using Svg.

### Testing (Not Live/Not on a server)

Each module contains its own unit tests, located in the `src/test/java` directory. These tests can be run using the command `./gradlew test` (Linux/Mac) or `gradlew test` (Windows). 
The tests are run automatically when a PR is opened, and the results are displayed in the PR.

For testing the web-files, you can go to `core/src/test/js/*`, which has `.mjs` files that can be run to test.

Testing is expected to have been complete before a PR is opened, and the tests should pass before the PR is merged. If the tests fail, the PR will be rejected.

## Critical Rules
1. All code must be original or properly attributed. Plagiarism will not be tolerated.
2. Braces on _every_ `if`, `for`, `while`, and `do` statement, even if the body is short or single line.
3. Comments carry intent: explain *why* something non-obvious is done. Do not narrate what it used to do, or what the next line says. Change history belongs in the PR description.
4. *No References to private or local material* in code or comments. No local paths, no personal notes, nothing a reviewer on Github cannot open.
5. Clean up *only* where you are working. Dead configuration and stale comments may go, but in a separate commit from the functional changes. Do not sweep the wider tree.
       - This also goes with this: Do not leave the scope of the original PR. If you see something that needs fixing, make a new PR for it. Do not fix it in the current PR unless it is directly related to the changes being made.
6. Licensing is MIT. All code must be licensed under the MIT license, and all contributions must be made under the MIT license. No other licenses are allowed. If you are unsure, ask first!
       - An AI agent may not be added to any copyright or license statement. // An AI agent may not be able to determine the license of a piece of code, and may not be able to determine if it is compatible with the MIT license. If you are unsure, ask first!
7. Any AI usage must be disclosed in the PR description, and we would prefer if comments on the PR are made by a human, not an AI agent.
       - If a comment is AI generated, it should be disclosed as such, and the comment must be fully reviewed by a human before being posted.

## Code Layout:
- `core` - the core library for the plugin and mod, which contains the main logic and API for the project.
- `fabric` - the mod for Fabric servers, which contains the mod that allows clients to connect to the voice chat server.
- `spigot` - the plugin for Bukkit-based servers, which contains the plugin that allows clients to connect to the voice chat server.
- `velocity` - the plugin for Velocity servers, which contains a proxy server to forward connections to the relevant backend server using Svg.
- `docs` - the documentation for the project, which contains all user-facing documentation.
- `web/` - browser voice client sources (`web/lib` protocol/audio library, `web/def` default UI). Gradle `bundleWebAssets` ships flattened jar `web/` (`index.html` + UI + `svg.js` + worklets).

## When in doubt

Ask on the pull request rather than guessing. A question costs one message, a wrong answer can cost a reviewer an afternoon.