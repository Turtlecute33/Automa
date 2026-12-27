package app.automa.env

/**
 * The pinned downloads and packages of the guest (DESIGN §3). A change here needs a new [SETUP_VERSION],
 * so that installed apps run the setup steps again.
 */
object Pins {
    const val SETUP_VERSION = 7

    const val ALPINE_URL =
        "https://dl-cdn.alpinelinux.org/alpine/v3.25/releases/aarch64/alpine-minirootfs-3.25.1-aarch64.tar.gz"
    const val ALPINE_SHA256 = "ec3045bc27d4fdb0a6f4405f7f8a71058477832225c03f853f062e949d442964"
    const val ALPINE_MAX_BYTES = 32L shl 20

    /**
     * The opencode of the setup: the 2.x line (decision of the owner, 2026-11-18). The in-app update can install a newer
     * one of the same line; the setup never goes back to this one.
     */
    const val OPENCODE_VERSION = "2.6.7"
    const val OPENCODE_SHA256 = "5395ecbc685f6ead39d783c8fbb9cbdd0fbbd09b6435283e1ca7cb15f96074cc"
    const val OPENCODE_MAX_BYTES = 256L shl 20
    const val OPENCODE_ASSET = "opencode-linux-arm64-musl.tar.gz"

    /**
     * The recent opencode releases, for the update. Not `releases/latest`: the maintainers mark the 1.x line as
     * "latest" (research OC-1), and the update follows the line of [OPENCODE_VERSION].
     */
    const val OPENCODE_RELEASES = "https://api.github.com/repos/anomalyco/opencode/releases?per_page=30"

    fun opencodeUrl(version: String) = "https://github.com/anomalyco/opencode/releases/download/v$version/$OPENCODE_ASSET"

    /**
     * Alpine packages. libgcc and libstdc++ are for opencode and Claude Code (Bun programs), ripgrep also for Claude
     * Code, zstd unpacks the agent downloads; the rest is for the user.
     */
    val PACKAGES = listOf(
        "bash", "ca-certificates", "git", "github-cli", "less", "libgcc", "libstdc++", "ncurses-terminfo-base",
        "openssh-client-default", "ripgrep", "zstd",
    )

    /**
     * The coding agents that the user installs on demand (DESIGN §3). The install takes these versions; Update takes
     * the newest. The downloads are zstd files: the SHA-256 of the .zst, and for Claude Code also of the program.
     */
    const val CLAUDE_VERSION = "2.1.352"
    const val CLAUDE_ZST_SHA256 = "d224d6500c44b66e34b71734a03d51dee8e9b643c7588221cc5bf9ace20c6fd1"
    const val CLAUDE_SHA256 = "25faf184d030daada8f53e358b7d54f6b1f57a2e0937d8d7f1423c9213caede4"
    const val CLAUDE_BASE = "https://downloads.claude.ai/claude-code-releases"
    const val CLAUDE_PLATFORM = "linux-arm64-musl"

    /** The newest stable Claude Code version (a plain text), for the update. */
    const val CLAUDE_STABLE = "$CLAUDE_BASE/stable"

    fun claudeUrl(version: String) = "$CLAUDE_BASE/$version/$CLAUDE_PLATFORM/claude.zst"
    fun claudeManifest(version: String) = "$CLAUDE_BASE/$version/manifest.json"
    fun claudeZstManifest(version: String) = "$CLAUDE_BASE/$version/manifest.zst.json"

    const val CODEX_VERSION = "0.180.0"
    const val CODEX_ZST_SHA256 = "86a0ec0e3dbf19e3e8c202006d9d373f901bea4b4448725e0bdbb0f617fb9f76"
    const val CODEX_ASSET = "codex-aarch64-unknown-linux-musl.zst"
    const val CODEX_LATEST = "https://api.github.com/repos/openai/codex/releases/latest"

    fun codexUrl(version: String) = "https://github.com/openai/codex/releases/download/rust-v$version/$CODEX_ASSET"

    /**
     * Antigravity CLI (`agy`): a tar.gz file with one program for Android (Bionic). Google stopped its musl build and
     * deleted the old files (2026-12), and its Linux build needs glibc. The Android build runs in the guest with the
     * Android system folders ([Env.argv]). Google gives only a SHA-512, in a manifest with the version and the link
     * (the link has a build number). The update reads the same manifest.
     */
    const val AGY_VERSION = "1.6.4"
    const val AGY_URL =
        "https://storage.googleapis.com/antigravity-public/antigravity-cli/1.6.4-4620199824064512/android-arm/cli_android_arm64.tar.gz"
    const val AGY_SHA512 =
        "9aa1b708783fe366e88b275c5bcfad0be29860e1b21bdb5e2e785a883f5af02bfed51e62b6fb4e79cd47af617ccbfa8974096efde271b38125ba9bd1d51651fc"
    const val AGY_MANIFEST = "https://antigravity-cli-auto-updater-974169037036.us-central1.run.app/manifests/android_arm64.json"

    /** The program in the tar.gz file. */
    const val AGY_PROGRAM = "antigravity"

    /** Size limit of an agent download (a .zst or .tar.gz file). */
    const val AGENT_MAX_BYTES = 256L shl 20
}
