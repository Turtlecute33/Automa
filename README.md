<div align="center">

<img src="docs/logo.svg" width="96" alt="Automa logo">

# Automa

**Open-source app to run AI coding agents on Android.**<br>
opencode, Claude Code, Codex and Antigravity in a local Linux environment, with git and the GitHub
CLI. No Termux, no root, no remote computer, no trackers.

[![Android 15+](https://img.shields.io/badge/Android-15%2B-3DDC84?logo=android&logoColor=white)](#build)
[![GrapheneOS](https://img.shields.io/badge/GrapheneOS-ready-1B3A4B)](#security)
[![Release](https://img.shields.io/github/v/release/Turtlecute33/Automa?include_prereleases&color=1B3A4B)](https://github.com/Turtlecute33/Automa/releases)
[![License: GPL-3.0](https://img.shields.io/badge/License-GPL--3.0-blue)](LICENSE)

<img src="docs/banner.png" width="100%" alt="Automa for Android: the home screen with open sessions, a Claude Code chat with a permission card for a README edit, and the opencode terminal UI. Synthetic data.">

[Download](#download) · [How it works](#how-it-works) · [Agents](#agents) ·
[Features](#features) · [Security](#security) · [Limits](#limits) · [Privacy](#privacy)

</div>

## Why Automa

To use a coding agent from a phone, you usually need a remote control for a computer that stays on,
or a Linux setup that you make by hand in Termux. I made Automa to do the work on the phone itself:

- **Local**: the agents, git and your repositories are on the phone, in a small Alpine Linux system.
  Only the AI model runs at its provider, which gets your prompts and the code that the agent reads.
- **Made for touch**: each permission request, question and plan of an agent is a card with buttons.
  The terminal UI of each agent is one tap away.
- **Careful**: the setup checks each download, your keys are encrypted, and a cloned repository
  cannot start programs before you trust it.
- **Small**: a 3.3 MB APK. After the setup, the environment uses about 330 MB (estimates).

## How it works

1. **Tap Install.** Automa downloads Alpine Linux, git, the GitHub CLI and opencode, and runs them
   with PRoot, without root access.
2. **Connect a model.** Add an API key for opencode, or install Claude Code, Codex or Antigravity
   and log in with your own account.
3. **Log in to GitHub and clone a repository.** Automa shows a code, and you type it on github.com.
   You can also use Claude Code with no project, in your home folder.
4. **Tell the agent what to do**, in the chat or in its terminal UI. It continues with the screen
   off.
5. **Commit, push and make releases** from the phone.

## Agents

| Agent | Model access | Install |
| --- | --- | --- |
| [opencode](https://github.com/anomalyco/opencode) 2.x | Tokens for Friends (TFF), an OpenAI-compatible gateway, with your `TFF_API_KEY` | Part of the setup |
| Claude Code | Your Claude account | Settings → Coding agents |
| Codex | Your ChatGPT account | Settings → Coding agents |
| Antigravity CLI (`agy`) | Your Google account | Settings → Coding agents |

Each optional agent is a download of about 85 to 120 MB and uses about 275 to 320 MB on the phone
(estimates). Remove deletes the program, but your login stays.

## Features

- **Chat**: formatted answers, the task list, and a card for each command and file change with its
  output and diff. Chips change the model, the mode and the effort. A message that you send while
  the agent works waits in a queue.
- **Permission cards**: Yes, "do not ask again" rules, or No with a note for the agent.
- **Terminal**: full screen, with two rows of extra keys for Esc, Tab, Ctrl, Alt, paste and the
  arrows. Pinch to change the text size.
- **GitHub**: clone by `owner/repo`, by an https link or from your account list. After the login,
  private clones, push, `gh pr create` and `gh release create` work with no more questions.
- **Runs in the background**: a notification shows the open sessions and stops them.
- **Files and sharing**: the home folder is in the system Files app. Share the selected text or the
  whole session.
- **Update**: one tap installs the newest agents and Alpine packages.
- **App lock**: fingerprint, face or screen lock.

## Security

| Risk | What Automa does |
| --- | --- |
| A changed download | The setup and the agent installs have pinned SHA-256 or SHA-512 digests. An update must match the digest that the publisher gives. Alpine signs its packages. |
| A hostile repository | Its hooks, MCP servers and project settings do not start before you trust the folder. opencode never loads the project configuration, unless you change that. |
| A hidden command | A permission card shows all of what it approves: control characters become visible, long lines wrap, and a moved file shows both paths. |
| Stolen keys and tokens | An Android Keystore key (StrongBox when available) encrypts the GitHub token and the API keys. The token is never in `.git/config` or in a link. Commits use your GitHub no-reply address. |
| Another app on the phone | The local servers of opencode and Antigravity need a random password or token. A link from a program opens only after you see its host and tap. The Files entry never leaves the home folder and closes with the app lock. |
| A session that stays | A stop ends each process of the session. Logout deletes the GitHub token from the app; revoke it on GitHub too. |
| A memory bug, or an attacker on the network | Memory tagging (MTE) in sync mode. The app uses HTTPS only, with system CAs only. No backup of app data. |

The details for each agent are in [docs/security.md](docs/security.md).

## Limits

- **An agent can read your API keys and the GitHub token**, because each session gets them as
  environment variables, the same as on a computer. The logins of the optional agents, and keys that
  you add with `/connect` in opencode, are plain files in app storage.
- **opencode in Build mode does not ask** before it runs commands or changes files. Text in a
  repository can tell the model what to do. For a repository that you do not know, use Plan mode, or
  Codex with "Ask before changes".
- **Codex runs without its own sandbox**, because that sandbox cannot run under PRoot. The Android
  app sandbox is the limit for all agents.
- **DNS queries of the Linux system are not encrypted.** They go to the DNS servers of your phone.

## Privacy

Automa has no analytics, no crash reporter, no ads and no Google Play Services. It turns off the
share links, the telemetry and the self-update of the agents. One exception: in the terminal UI of
Antigravity, turn off "Enable Telemetry" in `/config`. See
[the defaults](docs/security.md#privacy-defaults-of-the-agents). The app and the agents connect to:

| Host | When |
| --- | --- |
| `dl-cdn.alpinelinux.org` | Setup, update, and `apk` in a shell |
| `github.com`, `api.github.com`, `release-assets.githubusercontent.com` | Setup, install and update of opencode and Codex; git and gh |
| `gateway.trytokenfactory.dev` | The TFF model list (when you save the key, tap reload, or the setup runs), and each prompt in opencode |
| `downloads.claude.ai` | Claude Code install and update |
| `claude.com`, `platform.claude.com`, `api.anthropic.com` | Claude Code: login and each prompt |
| `auth.openai.com`, `chatgpt.com` | Codex: login and each prompt |
| `storage.googleapis.com`, `antigravity-cli-auto-updater-974169037036.us-central1.run.app` | Antigravity install and update |
| `accounts.google.com`, `oauth2.googleapis.com`, other Google hosts (`*.googleapis.com`) | Antigravity: login and each prompt |

Installs and updates run only when you tap them. A small donation card shows when you open the app,
first 7 days after the install, then at most once each 3 months. It makes no request. The links in
Settings › Support (donations, X and Nostr) open in your browser.

## Download

<a href="https://fonte.turtlecute.org/add/#https://github.com/Turtlecute33/Automa"><img src="https://fonte.turtlecute.org/badge/get-it-on-fonte.svg" alt="Get Automa on Fonte" height="80"></a>

[Fonte](https://github.com/Turtlecute33/Fonte) installs Automa from this repository and keeps it up
to date. You can also get the APK from [Releases](https://github.com/Turtlecute33/Automa/releases)
or from [Zapstore](https://zapstore.dev/apps/app.automa). Automa needs an arm64 phone.
Report problems in [Issues](https://github.com/Turtlecute33/Automa/issues).

Before you install, check the signing certificate. Its SHA-256 fingerprint is:

```text
60598a4292083f57b4a8b928f96a7f88f094fd0528a4c7c2a60df36f635a6b40
```

Compare it with the output of `apksigner verify --print-certs <file>.apk`, or use AppVerifier.
Do not install an APK with a different certificate.

On GrapheneOS, open App info of Automa before the setup. Set "Native code debugging" to Allowed,
because PRoot uses `ptrace`, and keep "Restrict dynamic code loading" off.

## Build

Requirements: JDK 21, the Android SDK (platform 37.2), and the NDK that AGP selects.

```sh
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./gradlew :app:assembleDebug :app:testDebugUnitTest
```

Release builds are signed with the key that `scripts/make-release-key.sh` makes; without it,
`assembleRelease` makes an unsigned APK. The release APK is about 3.3 MB (estimate). The project
layout, the tests and the internals are in [docs/development.md](docs/development.md).

## License

Automa is free software under the [GNU General Public License v3.0](LICENSE). It includes PRoot
(GPL-2.0-or-later), talloc (LGPL-3.0-or-later) and libandroid-shmem (BSD-3-Clause) from the Termux
packages, the Termux terminal-emulator and terminal-view (Apache-2.0), and the JetBrains Mono font
([OFL-1.1](docs/licences/)). It uses AndroidX, Jetpack Compose and Kotlin coroutines (Apache-2.0),
and Material Symbols icons (Apache-2.0). Alpine Linux, git, the GitHub CLI and the agents are
downloads with their own licences.

---

<sub>Automa is an independent project. It is not affiliated with opencode, Anomaly, Anthropic,
OpenAI, Google, Tokens for Friends, Termux, Alpine Linux or GitHub. More open-source apps by
Turtlecute: <a href="https://apps.turtlecute.org">apps.turtlecute.org</a>.</sub>
