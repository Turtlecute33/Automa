package app.automa.chat

import app.automa.env.Env
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.nio.file.Files

/** What the user selects in a running chat. */
enum class Setting { Model, Mode, Effort }

/** The guest files and programs that a driver can use. A fake in the tests. */
interface Guest {
    /**
     * The text of the guest file [path] when it is in the guest folder [within] (after links) and at most [max]
     * bytes, else null. With a folder in [within], also null for a login file ([Env.isLogin]).
     */
    fun read(path: String, max: Int, within: String = "/"): String?

    /** True when [path] is in the guest folder [within] (after links) and no file, folder or link is there. */
    fun isNew(path: String, within: String): Boolean

    /** Runs [command] in the guest folder [cwd] and returns its exit code. */
    suspend fun exit(command: List<String>, cwd: String): Int

    /** Adds [text] at the end of the guest file [path] (made when it is missing). False on an error. */
    fun append(path: String, text: String): Boolean
}

/** [Guest] on the real guest system. A path cannot leave the guest root (no `..` or link out). */
class EnvGuest(private val env: Env) : Guest {
    override fun read(path: String, max: Int, within: String): String? = runCatching {
        val root = File(env.rootfs, within.removePrefix("/")).canonicalFile
        val file = File(env.rootfs, path.removePrefix("/")).canonicalFile
        if (!file.path.startsWith(root.path + File.separator) || !file.isFile || file.length() > max) return null
        // A chat in the home folder has the agent logins below it: no card shows them (review SEC-22).
        if (within != "/" && Env.isLogin(file.path.removePrefix(env.rootfs.canonicalPath))) return null
        // The file can grow after the check: read at most max bytes (review KM-M-06).
        val bytes = file.inputStream().use { it.readNBytes(max + 1) }
        if (bytes.size > max) null else bytes.toString(Charsets.UTF_8)
    }.getOrNull()

    override fun isNew(path: String, within: String): Boolean = runCatching {
        val root = File(env.rootfs, within.removePrefix("/")).canonicalFile
        val named = File(env.rootfs, path.removePrefix("/"))
        val file = named.canonicalFile
        file.path.startsWith(root.path + File.separator) && !file.exists() && !Files.isSymbolicLink(named.toPath())
    }.getOrDefault(false)

    override fun append(path: String, text: String): Boolean = runCatching {
        val root = env.rootfs.canonicalFile
        val file = File(root, path.removePrefix("/")).canonicalFile
        if (!file.path.startsWith(root.path + File.separator)) return false
        // Only a regular file or a new one: a write to a FIFO waits for ever (review KM-M-06).
        if (file.exists() && !file.isFile) return false
        file.parentFile?.mkdirs()
        file.appendText(text)
        true
    }.getOrDefault(false)

    override suspend fun exit(command: List<String>, cwd: String) = env.run(listOf("/bin/bash", "-lc", "exec \"\$@\"", "automa") + command, cwd)
}

/**
 * The protocol of one agent (DESIGN §13). [run] starts the program and reads its messages until it ends. All the
 * protocol state changes on one serial context: the messages and the user actions do not overlap. The protocol
 * parts have no Android types, so that the tests can drive them with scripted messages.
 */
@OptIn(ExperimentalCoroutinesApi::class)
abstract class Driver(val dir: String) {
    /**
     * The chat is in the home folder, with no project. It holds the settings of the user, not of a cloned repository, and
     * Claude Code never saves a trust answer for it. So the chat needs no trust question there (review SEC-27).
     */
    protected val home = dir == Env.HOME

    protected val flow = MutableStateFlow(ChatState())
    val state: StateFlow<ChatState> = flow.asStateFlow()

    private val serial = Dispatchers.Default.limitedParallelism(1)
    private var sink: (suspend (JSONObject) -> Unit)? = null
    @Volatile private var pipe: Pipe? = null
    private var keys = 0

    /**
     * The model, effort and mode that the user selected last in a chat of this agent. After the start, the driver
     * selects each one that the agent offers.
     */
    var defaults: Map<Setting, String> = emptyMap()

    /** The start and the [defaults] are done: the queue can go. */
    private var started = false

    /** The time limit of the start messages ([limited]). A test sets a short one. */
    internal var startMs = START_MS

    /** The agent program and its arguments. */
    internal abstract fun command(): List<String>

    /** Extra environment variables for the agent. */
    protected open fun environment(): Map<String, String> = emptyMap()

    /** Work before the start, for example a question to the user. Returns false to not start. */
    internal open suspend fun prepare(): Boolean = true

    /** The first messages after the start (a handshake). */
    internal abstract suspend fun begin()

    /** One message of the agent. */
    abstract suspend fun receive(json: JSONObject)

    /** Sends a user message. */
    abstract suspend fun send(text: String)

    /** Answers the request [ask]. */
    abstract suspend fun answer(ask: Ask, answer: Answer)

    /** Stops the turn that runs now. */
    abstract suspend fun interrupt()

    /** Changes a setting for the next turns. */
    abstract suspend fun select(setting: Setting, id: String)

    /**
     * The user selects [id]. During the start, the kept choice of the last chat must not replace it ([preset]): the kept
     * "Accept edits" came after a "Plan" of the user.
     */
    suspend fun choose(setting: Setting, id: String) = withContext(serial) {
        defaults -= setting
        select(setting, id)
    }

    /** The command line that opens the same session in the agent's terminal UI, or null for a new session. */
    abstract fun terminal(): String?

    /** The agent ended: waiting calls must fail. */
    protected open fun closed() = Unit

    /** Starts the agent in [env] and reads until it ends. Runs in [scope] (the scope of the chat). */
    suspend fun run(env: Env, scope: CoroutineScope) {
        if (!withContext(serial) { prepare() }) return
        val pipe = try {
            // Only NonCancellable, no other dispatcher: then the new process comes back also when the chat closes during
            // the start, and the check below stops it. With a dispatcher change, withContext drops its result after a
            // cancel (review SEC-24).
            withContext(NonCancellable) { Pipe.start(env, dir, command(), environment()) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            end("The agent did not start (${e.javaClass.simpleName})")
            return
        }
        this.pipe = pipe
        // A close during the start: the process must not stay (review SEC-24).
        if (!currentCoroutineContext().isActive) {
            withContext(NonCancellable + Dispatchers.IO) { pipe.stop() }
            return
        }
        read(pipe, scope)
    }

    /** Talks with the agent on [pipe] until it ends. Runs in [scope]. */
    internal suspend fun read(pipe: Pipe, scope: CoroutineScope) {
        attach { json -> withContext(Dispatchers.IO) { pipe.send(json) } }
        scope.launch(serial) {
            safely { begin() }
            preset()
        }
        val queue = drive(scope)
        var code: Int? = null
        try {
            code = runInterruptible(Dispatchers.IO) { pipe.read { json -> scope.launch(serial) { safely { receive(json) } } } }
        } finally {
            queue.cancel()
            // Also after a close (a cancel): the waiting calls of user actions must fail, else they wait for ever and keep
            // the driver (review DS-L-70, DS-L-78, KM-M-31).
            withContext(NonCancellable + serial) {
                closed()
                val exit = code
                // Not after an end with a reason ([limited]): the reason stays.
                if (exit != null && flow.value.ended == null) {
                    val errors = clean(pipe.errors()).lines().filter { it.isNotBlank() }.takeLast(6).joinToString("\n")
                    end(if (exit == 0) "The agent ended." else "The agent ended with code $exit." + if (errors.isNotEmpty()) "\n$errors" else "")
                }
            }
        }
    }

    /**
     * Selects the [defaults] that the agent offers (the model first: the efforts and modes can depend on it), then lets
     * the queue go. Not after a failed start or with no login: a select would only give an error. An agent that does
     * not answer must not stop the queue: at most [PRESET_MS].
     */
    internal suspend fun preset() = withContext(serial) {
        if (flow.value.ended == null && flow.value.login == null) withTimeoutOrNull(PRESET_MS) {
            for (setting in listOf(Setting.Model, Setting.Effort, Setting.Mode)) {
                val id = defaults[setting] ?: continue
                val s = flow.value
                val (current, options) = when (setting) {
                    Setting.Model -> s.model to s.models
                    Setting.Effort -> s.effort to s.efforts
                    Setting.Mode -> s.mode to s.modes
                }
                if (id != current && options.any { it.id == id }) select(setting, id)
            }
        }
        started = true
        next()
    }

    /**
     * Sends [text] when the agent is free and no other message waits, else puts it at the end of the queue. Each [send]
     * sets `busy` before its first suspension, so a check and a send cannot overlap with another send.
     */
    suspend fun submit(text: String) = withContext(serial) {
        val s = flow.value
        when {
            s.queue.isEmpty() && free(s) -> send(text)
            s.queue.size < MAX_QUEUE -> update { it.copy(queue = it.queue + Queued(key("queued"), text)) }
        }
    }

    /** Removes the message [key] from the queue. */
    fun unqueue(key: String) = flow.update { s -> s.copy(queue = s.queue.filterNot { it.key == key }) }

    /** Takes all messages out of the queue: a Stop gives them back to the composer, so that no new turn starts. */
    fun drain(): List<String> = flow.getAndUpdate { it.copy(queue = emptyList()) }.queue.map { it.text }

    /** Each change of the state can free the agent: then the next message of the queue goes. Until a cancel. */
    internal fun drive(scope: CoroutineScope) = scope.launch(serial) { flow.collect { if (it.queue.isNotEmpty() && free(it)) next() } }

    /** The agent can take a message now. */
    private fun free(s: ChatState) = started && !s.busy && !s.starting && s.asks.isEmpty() && s.ended == null

    /** Sends the first message of the queue when the agent is free. One atomic take: a removal by the user cannot cross it. */
    private suspend fun next() {
        val before = flow.getAndUpdate { if (free(it)) it.copy(queue = it.queue.drop(1)) else it }
        if (free(before)) before.queue.firstOrNull()?.let { send(it.text) }
    }

    /** Where the messages to the agent go. [run] sets the pipe; the tests set a list. */
    fun attach(sink: suspend (JSONObject) -> Unit) {
        this.sink = sink
    }

    /** Stops the agent and its child processes. Not on the main thread. */
    fun stop() {
        pipe?.stop()
    }

    /** Writes [json] to the agent. Throws when the agent has not started or has ended. */
    protected suspend fun write(json: JSONObject) {
        (sink ?: throw IllegalStateException("The agent did not start"))(json)
    }

    protected fun update(change: (ChatState) -> ChatState) = flow.update(change)

    /** A new list key. */
    protected fun key(prefix: String) = "$prefix-${keys++}"

    /** The card id of the JSON-RPC request [id]: 1 and "1" are two requests, so the type is part of it (review DS-L-11). */
    protected fun cardId(id: Any) = "r" + if (id is String) JSONObject.quote(id) else id.toString()

    protected fun add(entry: Entry) = update { it.copy(entries = limit(it.entries + entry)) }

    /** Replaces the entry with [key], or adds one when there is none. */
    protected fun put(key: String, entry: (Entry?) -> Entry) = update { s ->
        val i = s.entries.indexOfFirst { it.key == key }
        if (i < 0) s.copy(entries = limit(s.entries + entry(null))) else s.copy(entries = s.entries.toMutableList().also { it[i] = entry(it[i]) })
    }

    /** At most [MAX_ROWS] rows: the oldest go (review SEC-20). */
    private fun limit(entries: List<Entry>) = if (entries.size > MAX_ROWS) entries.drop(entries.size - MAX_ROWS + MAX_ROWS / 10) else entries

    /** The entry with [key], or null. */
    protected fun find(key: String): Entry? = flow.value.entries.lastOrNull { it.key == key }

    protected fun note(text: String, error: Boolean = false) = add(Entry.Note(key("note"), clean(text).take(2000), error))

    protected fun ask(ask: Ask) = update { it.copy(asks = it.asks + ask) }

    protected fun done(id: String) = update { s -> s.copy(asks = s.asks.filterNot { it.id == id }) }

    protected fun fail(e: Exception) = note(e.message ?: e.javaClass.simpleName, error = true)

    protected fun end(reason: String) = update { it.copy(ended = reason, busy = false, starting = false, asks = emptyList()) }

    /**
     * Runs the start messages [block] with a time limit: an agent that does not answer must not keep the chat in
     * "Starting" for ever. After the limit, the chat ends and the agent stops.
     */
    protected suspend fun limited(block: suspend () -> Unit) {
        try {
            withTimeout(startMs) { block() }
        } catch (_: TimeoutCancellationException) {
            end("The agent did not answer at the start.")
            withContext(Dispatchers.IO) { stop() }
        }
    }

    /** A bad message must not stop the chat: it becomes an error line. */
    private suspend fun safely(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fail(e)
        }
    }

    /** Runs a user action on the serial context. An error becomes an error line. */
    protected suspend fun act(block: suspend () -> Unit) = withContext(serial) { safely(block) }
}

private const val MAX_ROWS = 2000
private const val PRESET_MS = 30_000L
private const val START_MS = 90_000L

private val ID = Regex("[A-Za-z0-9_-]{1,128}")

/** An agent session id that can go into a shell command line (review SEC-25). */
fun safe(id: String) = ID.matches(id)

private val ANSI = Regex("""\u001B(\[[0-?]*[ -/]*[@-~]|\][^\u0007\u001B]*(\u0007|\u001B\\)|[@-Z\\-_])""")

/**
 * Text from the agent or a repository for the screen: no terminal escape sequences and no control characters.
 * Invisible format characters (bidi controls, zero-width characters) become visible marks, so that the screen shows
 * the real order of a command (review SEC-17). Not for a text that the user approves: see [exact].
 */
fun clean(text: String): String = show(ANSI.replace(text, ""), controls = false)

/**
 * A command, a path or a file change that the user approves: all of it shows. Each control character becomes a visible
 * mark. [clean] takes an escape sequence away with the text in it, and a shell runs that text (review SEC-28).
 */
fun exact(text: String): String = show(text.replace("\r\n", "\n").removeSuffix("\r"), controls = true)

private fun show(text: String, controls: Boolean): String {
    val out = StringBuilder(text.length)
    for (c in text) {
        when {
            c == '\n' || c == '\t' -> out.append(c)
            c.isISOControl() -> if (controls) out.mark(c)
            Character.getType(c) == Character.FORMAT.toInt() || c == '\u2028' || c == '\u2029' -> out.mark(c)
            else -> out.append(c)
        }
    }
    return out.toString()
}

private fun StringBuilder.mark(c: Char) = append("<U+").append(c.code.toString(16).uppercase().padStart(4, '0')).append('>')
