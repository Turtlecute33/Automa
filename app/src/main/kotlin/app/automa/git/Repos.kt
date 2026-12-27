package app.automa.git

import androidx.compose.runtime.Immutable
import app.automa.env.Env
import app.automa.env.Tree
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.URI
import java.nio.file.Files

@Immutable
data class Repo(val name: String, val branch: String?)

/** The clone job: its last output [line] while it runs, then the errors by repository. */
@Immutable
data class Clone(val line: String = "", val errors: Map<String, Throwable> = emptyMap()) {
    val running get() = errors.isEmpty()
}

/** The repositories in `/root/repos` (DESIGN §2) and the clone command. */
class Repos(private val env: Env) {
    private val _list = MutableStateFlow<List<Repo>>(emptyList())
    val list: StateFlow<List<Repo>> = _list.asStateFlow()

    /** The folder of the clone that runs: it is not a repository yet. */
    @Volatile private var partial: String? = null

    suspend fun refresh() = withContext(Dispatchers.IO) { _list.value = scan(env.repos).filter { it.name != partial } }

    private val _clone = MutableStateFlow<Clone?>(null)

    /** The clone job that runs, or the errors of the last one; null after a job with no error. */
    val clone: StateFlow<Clone?> = _clone.asStateFlow()
    private var job: Job? = null

    /**
     * Clones [specs] one after the other in [scope] (the app scope); an error does not stop the others. A rotation, the app
     * lock or another app does not stop the job (DESIGN §4), only [cancel]. Main thread only.
     */
    fun start(scope: CoroutineScope, specs: List<String>) {
        if (job?.isActive == true || specs.isEmpty()) return
        val before = job
        _clone.value = Clone()
        job = scope.launch {
            // A cancelled job still deletes its part of a folder.
            before?.join()
            val errors = LinkedHashMap<String, Throwable>()
            specs.forEachIndexed { i, spec ->
                val prefix = if (specs.size > 1) "${i + 1}/${specs.size} $spec: " else ""
                // Null after a cancel: a late output line must not bring the job back on the screen.
                fun show(line: String) = _clone.update { it?.copy(line = prefix + line) }
                show("")
                try {
                    clone(spec, ::show)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    errors[spec] = e
                }
            }
            _clone.value = if (errors.isEmpty()) null else Clone(errors = errors)
        }
    }

    /** Stops the clone job, or forgets its errors. */
    fun cancel() {
        job?.cancel()
        _clone.value = null
    }

    /** Stops the clone job and waits for its end (before a reset: it must not write into the guest). */
    suspend fun stop() {
        cancel()
        job?.join()
    }

    /** Clones [input] (`owner/repo` or an https URL) into `/root/repos/<name>`. Returns the name. */
    private suspend fun clone(input: String, line: (String) -> Unit): String = env.foreground {
        val source = source(input) ?: throw IOException("Type owner/repo or an https link")
        if (withContext(Dispatchers.IO) { File(env.repos, source.name).exists() }) {
            throw IOException("A repository with the name ${source.name} is already there")
        }
        env.repos.mkdirs()
        partial = source.name
        var last = ""
        var code = -1
        try {
            code = env.run(source.program, Env.REPOS) { last = it; line(it) }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                // A stopped or failed clone can leave a part of the folder, and a new try would then fail. The check
                // above proved that the folder was not there before (review KM-M-12).
                if (code != 0) { val _ = runCatching { Tree.delete(File(env.repos, source.name)) } }
                partial = null
                refresh()
            }
        }
        if (code != 0) throw IOException("The clone failed: ${last.ifBlank { "exit code $code" }}")
        source.name
    }

    /** [name] is a folder in the list; the shell can make names that a clone here does not (review SEC-7). */
    suspend fun delete(name: String) = withContext(Dispatchers.IO) {
        require(name.isNotEmpty() && '/' !in name && name != "." && name != "..")
        Tree.delete(File(env.repos, name))
        refresh()
    }

    /** The guest command for a clone, and the folder name. */
    data class Source(val program: List<String>, val name: String)

    companion object {
        /**
         * The repositories in [dir], by name. Not a symbolic link: a guest program can link another folder (for example
         * the home folder) into the list, and a chat there would get that folder (review KM-M-05).
         */
        fun scan(dir: File): List<Repo> = dir.listFiles().orEmpty()
            .filter { !Files.isSymbolicLink(it.toPath()) && it.isDirectory && File(it, ".git").exists() }
            .map { Repo(it.name, branch(it)) }
            .sortedBy { it.name.lowercase() }

        private fun branch(dir: File): String? {
            val head = Tree.readSmall(File(dir, ".git/HEAD"))?.trim() ?: return null
            // A repository with the reftable format has this name for all branches: no branch is better than a wrong one.
            if (head == "ref: refs/heads/.invalid") return null
            return if (head.startsWith("ref: refs/heads/")) head.removePrefix("ref: refs/heads/") else head.take(7)
        }

        private val short = Regex("[A-Za-z0-9][A-Za-z0-9-]{0,38}/([A-Za-z0-9._-]{1,100})")

        /**
         * `owner/repo` is a GitHub repository. git asks gh for the token only when GitHub asks for a login, so
         * public repositories need no login (`gh repo clone` needs one for all).
         */
        fun source(input: String): Source? {
            val text = input.trim()
            short.matchEntire(text)?.let { match ->
                val name = match.groupValues[1].removeSuffix(".git")
                val url = "https://github.com/${text.removeSuffix(".git")}.git"
                return if (validName(name)) Source(listOf("git", "clone", "--", url, "${Env.REPOS}/$name"), name) else null
            }
            val uri = runCatching { URI(text) }.getOrNull() ?: return null
            // No user info: a password in the link would go into .git/config.
            if (uri.scheme != "https" || uri.host.isNullOrEmpty() || uri.rawUserInfo != null) return null
            val name = uri.path.orEmpty().trimEnd('/').substringAfterLast('/').removeSuffix(".git")
            if (!validName(name)) return null
            return Source(listOf("git", "clone", "--", text, "${Env.REPOS}/$name"), name)
        }

        fun validName(name: String) = name.isNotEmpty() && name.length <= 100 && name != "." && name != ".." &&
            name.all { it.isLetterOrDigit() || it in "._-" } && !name.startsWith("-")
    }
}
