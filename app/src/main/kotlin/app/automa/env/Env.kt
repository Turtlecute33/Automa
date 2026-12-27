package app.automa.env

import android.content.Context
import app.automa.chat.Pipe
import app.automa.data.Secrets
import app.automa.files.HomeProvider
import app.automa.term.SessionService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID

/**
 * The guest system and how to start a program in it with PRoot (DESIGN §3). Paths in [argv] that start with
 * `/` and are not the PRoot program are guest paths.
 */
class Env(private val context: Context, private val secrets: Secrets) {
    private val lib: String = context.applicationInfo.nativeLibraryDir
    val rootfs = File(context.noBackupFilesDir, "rootfs")
    private val tmp = File(context.cacheDir, "proot")

    /** The guest home folder `/root`, as a host path. */
    val home = File(rootfs, "root")
    val repos = File(home, "repos")

    val proot: String get() = "$lib/libproot.so"

    /** A host file in the guest: [guestPath] starts with `/`. */
    fun file(guestPath: String) = File(rootfs, guestPath.removePrefix("/"))

    /**
     * True when the user has no file at [guestPath] in the home folder. A symbolic link there, or in a folder above it (for
     * example to a dotfiles folder), is a file of the user: the app reads the target of a guest link as a host path, so it
     * cannot look at the file, and a write through the link fails.
     */
    fun absent(guestPath: String) = absent(file(guestPath), home)

    /** Tells the Files app that the home folder came, went or got locked ([HomeProvider]). */
    fun homeChanged() = HomeProvider.rootsChanged(context)

    /** The PRoot command line that runs the guest [program] in the guest folder [cwd]. argv[0] is [proot]. */
    fun argv(cwd: String, program: List<String>): List<String> = listOf(
        proot, "--kill-on-exit", "--link2symlink", "-L", "-0", "-r", rootfs.path,
        "-b", "/dev", "-b", "/proc", "-b", "/sys",
        // The Android linker and system libraries, for Antigravity: Google has only an Android build of it that can run
        // here (DESIGN §3). Each app can read these folders.
        "-b", "/system", "-b", "/apex", "-b", "/linkerconfig/ld.config.txt", "-w", cwd,
        // Only the guest variables go on: the PRoot variables point to host paths.
        "/usr/bin/env", "-u", "LD_LIBRARY_PATH", "-u", "PROOT_LOADER", "-u", "PROOT_TMP_DIR",
    ) + program

    /**
     * The process environment for [argv]: the guest variables, the secrets (here, not in argv, DESIGN §3) and the
     * PRoot variables. Also writes the DNS servers of the network that is active now.
     */
    suspend fun environment(): Map<String, String> {
        val secret = secrets.all()
        return withContext(Dispatchers.IO) {
            tmp.mkdirs()
            // An error here (a full disk) must not stop the start: the old servers stay.
            val _ = runCatching { Dns.write(context, file("/etc/resolv.conf")) }
            GUEST + secret + mapOf(
                "LD_LIBRARY_PATH" to lib,
                "PROOT_LOADER" to "$lib/libproot-loader.so",
                "PROOT_TMP_DIR" to tmp.path,
            )
        }
    }

    /**
     * Runs [program] with no terminal and gives each output line (stdout and stderr) to [line], on a background
     * thread. Returns the exit code. A cancel stops the process and its children.
     */
    suspend fun run(program: List<String>, cwd: String = HOME, line: (String) -> Unit = {}): Int {
        val mark = mark()
        return coroutineScope {
            // As in Driver.run: a cancel during the start must not lose the process, so that the finally stops it.
            val process = withContext(NonCancellable) { start(program, cwd, mark, NO_PROMPT, mergeErrors = true) }
                .also { it.outputStream.close() }
            val reader = launch(Dispatchers.IO) {
                // Pipe.lines: a line has a length limit (a git server can send one very long "remote:" line). Each line
                // also splits at a carriage return, as readLine does (progress text).
                val _ = runCatching { Pipe.lines(process.inputStream) { it.split('\r').forEach(line) } }
            }
            try {
                runInterruptible(Dispatchers.IO) { process.waitFor() }.also { reader.join() }
            } finally {
                // Nothing when the process has ended. Else a cancel: stop PRoot and all guest programs (research F-8),
                // and wait for them, so that the caller can delete what they wrote (review KM-M-12).
                if (process.isAlive) {
                    withContext(NonCancellable + Dispatchers.IO) { Procs.child(mark)?.let { Procs.stop(listOf(it), STOP_MS) } }
                }
                process.destroy()
            }
        }
    }

    /**
     * Starts [program] in the guest with pipes and no terminal. [mark] (from [mark]) goes into the guest environment,
     * so that [Procs.child] finds the process for a stop. [extra] adds variables.
     */
    suspend fun start(program: List<String>, cwd: String, mark: String, extra: Map<String, String> = emptyMap(), mergeErrors: Boolean = false): Process {
        val env = environment() + extra
        // No cancel between the start and the return: a lost Process would leave the program running (review SEC-24).
        // The dispatcher change still drops the result after a cancel, so the callers also wrap the call in
        // withContext(NonCancellable).
        return withContext(NonCancellable + Dispatchers.IO) {
            ProcessBuilder(argv(cwd, listOf(mark) + program)).redirectErrorStream(mergeErrors)
                .apply { environment().run { clear(); putAll(env) } }
                .start()
        }
    }

    /** A new mark for [start]: env sets it in the guest, and it is in the PRoot command line. */
    fun mark() = "AUTOMA_RUN=${UUID.randomUUID()}"

    /**
     * Runs [block] with the app in the foreground (SessionService.keep), so that the job keeps its network and is not
     * frozen when the user goes to another app (research F-9). Only for jobs that the user starts on the screen.
     */
    suspend fun <T> foreground(block: suspend () -> T): T = SessionService.keep(context, block)

    /** Runs [program] and returns its output, or null when it fails. */
    suspend fun output(program: List<String>, cwd: String = HOME): String? {
        val out = StringBuilder()
        val code = run(program, cwd) { synchronized(out) { out.appendLine(it) } }
        return if (code == 0) out.toString().trimEnd() else null
    }

    companion object {
        const val HOME = "/root"
        const val REPOS = "/root/repos"

        /** [Env.absent] for the host path [file] below the host path [home]. */
        fun absent(file: File, home: File) =
            generateSequence(file) { it.parentFile }.takeWhile { it != home }.none { Files.isSymbolicLink(it.toPath()) } && !file.exists()

        /** The name of the guest folder [dir] on the screen: `~` for the home folder. */
        fun name(dir: String) = if (dir == HOME) "~" else dir.substringAfterLast('/')

        /**
         * True for a guest file that holds a login of Claude Code, Codex, Antigravity (with no keyring, and its plugin
         * logins), opencode or gh. No screen and no other app gets them (review SEC-22, DS-L-28). Claude Code keeps the
         * key of a Console login in ~/.claude.json, and copies of that file.
         */
        fun isLogin(path: String) = path in LOGINS || path.startsWith("$HOME/.claude.json") || path.startsWith("$HOME/.claude/backups/")

        private val LOGINS = listOf(
            ".claude/.credentials.json", ".codex/auth.json", ".gemini/antigravity-cli/antigravity-oauth-token",
            ".config/antigravity/plugin-secrets.json", ".local/share/opencode/auth.json", ".config/gh/hosts.yml",
        ).mapTo(HashSet()) { "$HOME/$it" }

        private const val STOP_MS = 3000L

        /** The base guest environment. The opencode privacy flags are in /etc/profile.d/automa.sh. */
        val GUEST = mapOf(
            "HOME" to HOME,
            "USER" to "root",
            "LOGNAME" to "root",
            "SHELL" to "/bin/bash",
            "PATH" to "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
            "TERM" to "xterm-256color",
            "COLORTERM" to "truecolor",
            "LANG" to "C.UTF-8",
            "TMPDIR" to "/tmp",
            // No update checks by gh (DESIGN §8).
            "GH_NO_UPDATE_NOTIFIER" to "1",
            "GH_NO_EXTENSION_UPDATE_NOTIFIER" to "1",
            // No self-update of Antigravity in the background: Automa updates it (DESIGN §8). Only "true" works.
            "AGY_CLI_DISABLE_AUTO_UPDATE" to "true",
            // No logo in the Antigravity TUI: with it, the login screen is 37 lines and the field for the authorization
            // code is below the screen of a phone (it scrolls only with Shift and an arrow key, DESIGN §8).
            "AGY_CLI_HIDE_LOGO" to "true",
            // Antigravity (the chat and the TUI) opens a server on two loopback ports that answers each app with no
            // token, unless this is set (DESIGN §8, review SEC-26). 32 random bytes, new for each start of Automa.
            "ANTIGRAVITY_SERVER_CSRF_TOKEN" to ByteArray(32).also(SecureRandom()::nextBytes).let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) },
        )

        /** A process with no terminal cannot answer a question: git and gh fail at once instead. */
        private val NO_PROMPT = mapOf("GIT_TERMINAL_PROMPT" to "0", "GH_PROMPT_DISABLED" to "1")
    }
}
