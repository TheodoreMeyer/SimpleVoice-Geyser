# Contributing Guidelines

### Rules
- Contributed Code must be tested before being merged into Main Branch. This means that Pull requests should be opened first.
- Any Code contributed May NOT contain any viruses, Malware, or any other code of that type.
- Everything in contributed code MUST follow the [Minecraft EULA](https://www.minecraft.net/en-us/eula).
- All code must be original or properly attributed.
- This project is licensed under the [MIT License](https://github.com/TheodoreMeyer/SimpleVoice-Geyser/blob/master/LICENSE). All contributions are made under it, and no other license is allowed. If you are unsure, ask first.
- Do not reference private or local material in code or comments (local paths, personal notes, anything a reviewer on GitHub cannot open).

## Branches
- `master` holds the latest release and stable code.
- `dev` holds the code being worked on, and may contain bugs or unfinished features.
- Open your Pull Request against `dev`, unless it is a hotfix for `master` (most first time contributors and regular contributors will open the pull request to dev). A hotfix gets its own release when it applies.
- Other branches are temporary and are merged into `dev` or `master` when complete.

## Building and Testing
- Building needs Java 25 or newer. Run `./gradlew build` (Linux/Mac) or `gradlew build` (Windows).
- Each module keeps its Java tests in `src/test/java`. Run them with `./gradlew test`.
- The web files are tested with the `.mjs` files in `core/src/test/js`, for example `node --experimental-default-type=module core/src/test/js/microphone-audio.test.mjs`.
- The build, including the tests, runs automatically on every Pull Request. A Pull Request with failing tests will not be merged.

## First Time Contributors
- Please make sure that a Maintainer reviews your code.
- Read the AI Usage section below before opening your first Pull Request.

## Pull Requests
- Please make sure that your Pull Request is well described, and that you have tested the code personally.
- Fill out the PR template, and make sure to check the boxes that apply to your PR, a filled PR template helps on reviewing your PR faster and easier.
- Please make sure that your PR is not a duplicate of another PR, if you have the same change as another PR, please comment on the other PR your change.
- Keep each PR to one purpose. If you find something else that needs fixing, open a new PR for it, unless it is directly related to your changes.
- Clean up only where you are working. Removing dead configuration or stale comments is fine, but do it in a separate commit from the functional changes.
- Any change to the websocket protocol must be documented in `docs/api/protocol.md`.
- Draft PRs are considered untested, and not ready for review.

### Easy Steps:
1. Fork the repository into your own GitHub account.
2. Make your desired changes in your forked repository.
3. Do appropiate testing of your changes.

### Testing
- All code should be tested as appropriate before being merged. At minimum, the code should be tested to make sure it compiles and runs without errors. 
    For larger changes, please make sure to test the code in a real environment, and make sure all features work as expected.
    
- If you have written a PR that is not tested, you can leave it as a draft PR.

## Code Style
- Follow the style of the surrounding code.
- Use braces on every `if`, `for`, `while` and `do` in new or changed code, even when the body is a single line.
- Comments explain why something non-obvious is done. Do not narrate what the next line does or what the code used to do. Change history belongs in the PR description.

## AI Usage
- New contributors must disclose any use of AI in the PR description, with a short description of how it was used.
- A comment on a PR that was written by AI must say so, and a human must review it fully before it is posted. We prefer comments written by a human. It's okay to use AI to help you on coding, but AI is just a tool, please make sure you actually understand what the AI is doing in case of any failure on the code.
- An AI agent may not be added to any copyright or license statement.
- Instructions for AI agents working in this repository are in [Agents.md](https://github.com/TheodoreMeyer/SimpleVoice-Geyser/blob/master/Agents.md). This file wins if the two disagree.

## Showing Contributions
- If you want to be recognized for your contribution, please make sure to add your name to the Contributors.md file, and make sure to add a link to your GitHub profile.
     - For example: `- [TheodoreMeyer](https://github.com/theodoremeyer): Role in the project`
     - Make this part of your PR. Seperate PRs for only adding yourself to the Contributors.md file will be closed without merging.

## Issues
- Please make sure that All issues are well described, and are not closed unless:
  - the problem is fixed, as said the issue owner.
  - we think the problem is fixed, and the owner has not responded (but then a maintainer has to be the one to close it).
- Issues can't be duplicates of others, if you have the same problem, please comment on the other issue your problem.
