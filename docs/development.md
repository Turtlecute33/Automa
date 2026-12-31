# Development

The single source of truth is [DESIGN.md](DESIGN.md). The research findings are in
[research/](research/).

## How Automa runs Linux programs

From targetSdk 29, Android does not let an app start a program from its data folder. The native
library folder of the APK is executable, so PRoot and its loader are in the APK as `libproot.so`
and `libproot-loader.so`. PRoot runs the Alpine programs with `ptrace`; its loader maps them into
memory. Each session is `proot -0 -r rootfs … /bin/bash -l` on a pseudo-terminal of the Termux
terminal view. A foreground service holds the sessions and a partial wake lock.

Setup steps (each can run again; a failed setup continues): download and extract Alpine, write the
Automa files (`/etc/profile.d/automa.sh`, `/etc/gitconfig`, opencode config and theme, the TFF
model list), `apk upgrade` and `apk add`, download opencode. The details are in DESIGN §3.

To update PRoot, run `./scripts/fetch-proot.zsh`. The checked files are in `app/src/main/jniLibs`.

## Project layout

```
app/src/main/kotlin/app/automa/
  env/      Pins, Setup, Env (PRoot command), Agents (Claude Code, Codex, Antigravity), Tff (model list), Tar,
            Download, Dns, Tree
  term/     Sessions, SessionService, Look (colours and font), Links (xdg-open)
  chat/     Pipe (JSON lines), Rpc, Model, Claude and Codex drivers, ACP drivers (opencode, Antigravity), Chats
  git/      GitHub (device flow with gh), Repos
  data/     Vault, Secrets, Prefs
  files/    HomeProvider (documents provider)
  ui/       home, setup, term, chat, keys, settings, nav, theme
app/src/main/jniLibs/arm64-v8a/   PRoot, loader, talloc, libandroid-shmem (scripts/fetch-proot.zsh)
terminal/                         Termux terminal-emulator and terminal-view (Apache-2.0)
docs/                             DESIGN.md, security.md, research/, review/, LIVE-TESTS.md
```

## Validation

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
./gradlew :app:assembleRelease
```

- Unit tests: tar reader (unsafe names, links, pax and GNU names), clone sources, gh output, setup
  plan, version order, release data, secret names, resolv.conf, /proc parent PIDs, TFF model list,
  the chat protocols (scripted messages), the Antigravity manifest and trust, the Markdown reader and
  the line splitter.
- An independent privacy and security review:
  [review/privacy-security.md](review/privacy-security.md).
- Emulator (AOSP API 35, arm64, 4 KB pages), debug and release (R8) builds: setup, clone of a
  public repository, the opencode TUI (keys, Ctrl+P, Esc), a shell, the session notification and
  the Files app root.
- Emulator (Android 17, API 37, 16 KB pages): setup, setup update, the opencode TUI, and that a
  login cancel, a session close and "Stop all" leave no guest process.
- Emulator (Android 17, API 37), version 0.3.0: the opencode model list with a made-up TFF config
  shows only TFF models, the `catppuccin` theme, the extra keys and the session sheet, and a made-up
  key gives "Server answered HTTP 401".
- Emulator (Android 17, API 37), version 0.4.0: install, Remove and install again of Claude Code
  and Codex, their first-start screens, and the "Open the link" bar for both logins.
- Emulator (Android 17, API 37), versions 0.5.0 to 0.8.0: DESIGN §11 has the full list for each
  version.

Not tested yet:

- Antigravity with a Google login (live test L-11), and its Android build on GrapheneOS.
- Chat turns with a real agent (live test L-10), the TFF model list with a real key, and the Claude
  Code and Codex logins and tasks.
- GitHub login, push, and the clone of more than one repository, which needs a GitHub login.
- The behaviour on a Pixel with GrapheneOS.

The live tests for the owner are in [LIVE-TESTS.md](LIVE-TESTS.md).
