# Security of Automa

This page has the details behind the [Security](../README.md#security) section of the README. The
design rules are in [DESIGN.md](DESIGN.md). The independent review and its findings are in
[review/privacy-security.md](review/privacy-security.md).

## What Automa does

- The setup downloads have pinned SHA-256 digests: the Alpine minirootfs 3.25.1 and opencode 2.6.7.
  Alpine packages are signed by Alpine; the minirootfs has the keys.
- Update: opencode comes from the newest stable GitHub release of the 2.x line, checked with the
  SHA-256 that GitHub gives for the file. Automa does not install an older version or a pre-release.
- opencode 2.x has no shared background server in Automa (`~/.config/opencode/service.json`): each
  start has its own server, which ends with the session.
- Claude Code and Codex: the install has pinned SHA-256 digests (Claude Code 2.1.352, Codex
  0.180.0). An update takes the newest stable release with the SHA-256 of the publisher (the Claude
  Code manifest, the GitHub digest for Codex).
- Antigravity: the install has a pinned SHA-512 (Antigravity CLI 1.6.4, the Android build). An update takes the release
  of the Google manifest with its SHA-512, and only a link to the Android arm64 file of that version in
  Google storage. `AGY_CLI_DISABLE_AUTO_UPDATE=true` stops its own update in the background.
- Links from programs (the agent logins): Automa shows the host and opens the browser only after a
  tap. Only https links.
- Codex runs with `sandbox_mode = "danger-full-access"`, because its Linux sandbox cannot run under
  PRoot. The Android app sandbox is the limit, the same as for opencode and Claude Code. In the chat,
  the mode "Ask before changes" makes Codex ask before each command and each file change.
- A permission card shows all of what it approves: control characters become visible marks, a long
  line wraps, a moved file shows both paths, and a command names its folder when it is not the chat folder.
- Chat and trust: a cloned repository cannot start programs (hooks, MCP servers, project settings)
  before you trust it. Claude Code uses the trust that you gave in its terminal UI; until then the
  chat loads no project settings. Codex asks in the chat before its first start in a folder.
  `agy acp` loads the hooks and MCP servers of a repository (`.agents/`) with no trust question, so
  the Antigravity chat starts only in a folder that you trusted in the Antigravity terminal UI. The
  home folder needs no trust question: it has only your own settings. This does not trust the
  repositories in it.
- The opencode chat (`opencode acp`) has a server on 127.0.0.1 inside. It gets a new random password
  at each start (opencode 2.x makes it; for 1.x, Automa gives it), so other apps on the phone cannot
  use it. Antigravity (chat and terminal UI) also has a server on 127.0.0.1: Automa gives it a random
  token at each app start, so it refuses other apps (HTTP 401). The chat itself opens no port.
- The GitHub token and the API keys are encrypted with an AES-256-GCM key in the Android Keystore
  (StrongBox when available). The APK has no OAuth client ID and no API key.
- git uses the GitHub CLI as its credential helper, so the token is never in `.git/config` or in a
  link. Commits use your GitHub no-reply address, not your private e-mail address.
- The secrets go to the guest in the process environment, not on the command line.
- The TFF model list: the request with your key has no redirects, so the key goes to no other host.
  Automa accepts only model names with plain characters (no terminal control sequences).
- A cloned repository cannot start code when opencode opens: opencode does not load the project
  `opencode.json` and `.opencode/` (plugins, MCP commands). To use them in your own projects, put
  `unset OPENCODE_DISABLE_PROJECT_CONFIG` in `~/.profile`.
- A stop or a close ends each process of the session, not only PRoot.
- No recents preview. "Stop all" needs an unlocked phone. Only the session on the screen can set
  the clipboard.
- The tar reader refuses absolute paths, `..` and writes through a symbolic link. The documents
  provider never leaves the home folder (no `..`, and it does not follow links), and it refuses
  new access while the app lock is on (a file that an app opened before the lock stays open).
- No backup of app data, hardened memory (`memtagMode="sync"`), HTTPS only with the system CAs.

## GrapheneOS

Set "Native code debugging" to Allowed for Automa (App info): PRoot uses `ptrace`. If it is blocked,
the setup tells you and opens App info. Also, do not turn on "Restrict dynamic code loading" for
Automa: PRoot loads the Linux programs from app storage, and opencode uses a JIT compiler.

## Limits

- The programs in a session can read the secrets in their environment, the same as on a computer.
  Keys that you add with `/connect` in opencode go into a plain file in app storage
  (`~/.local/share/opencode`). Use the API keys screen of Automa for encrypted keys. The logins of
  Claude Code, Codex and Antigravity are also plain files (`~/.claude`, `~/.codex`, `~/.gemini`).
- The guest sends DNS queries without encryption. Automa gives it the same DNS servers as Android:
  the Private DNS server in strict mode, else the servers of the network or the VPN
  ([research F-5](research/feasibility.md)).
- opencode in Build mode runs commands and changes files with no card: this is its default, and
  only reads of `.env` files ask. Text in a repository (for example `AGENTS.md`) can tell the model
  what to do. For a repository that you do not know, use Plan mode, or Codex with "Ask before
  changes".
- Logout deletes the token from the vault. Sessions and chats that are open keep it until you close
  them. The token stays valid on GitHub until you revoke it (Settings → Applications → GitHub CLI).

## Privacy defaults of the agents

opencode (you can change these defaults in `~/.config/opencode/opencode.json` and `~/.profile`):

- No share links (`"share": "disabled"`), no update check, no free OpenCode Zen models.
- No model list from models.dev: opencode uses its built-in list.
- Only the TFF provider (`"enabled_providers": ["tff"]`). Automa writes the TFF provider and its
  models to the managed config `/etc/opencode/opencode.json`. To use other providers, remove
  `enabled_providers` from `~/.config/opencode/opencode.json`.
- The OpenCode Zen provider is off (`"disabled_providers": ["opencode"]`). Its free model would
  send your first prompt to opencode.ai before you select a provider.

The other agents:

- Claude Code: `CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC=1` (no telemetry, error reports or
  self-update).
- Codex (`~/.codex/config.toml`): no analytics, no feedback upload, no update check.
- Antigravity: no self-update. The chat starts with `--disable-telemetry`. Its terminal UI has no
  such option: turn off "Enable Telemetry" in `/config` (Antigravity keeps it with your Google
  account).
