package app.automa.chat

import org.json.JSONArray
import org.json.JSONObject

/**
 * An agent through the Agent Client Protocol (JSON-RPC over stdio, DESIGN §13): opencode (`opencode acp`, research OC-1
 * to OC-17) and Antigravity (`agy acp`). Permissions and question forms (`elicitation/create`) become cards.
 */
abstract class AcpDriver(dir: String) : Driver(dir) {
    private val rpc = Rpc(::write, ::request, ::notify)
    protected var session = ""
    protected var version = ""
    protected var turns = 0

    /** The text of the main agent in the turn that runs now. */
    protected var last = ""

    /** The ids of the config options for the model, the effort and the mode (research OC-12). */
    private var ids = mapOf<Setting, String>()

    /** The tool calls, merged from their updates (research OC-7). */
    private val tools = HashMap<String, JSONObject>()

    /** The open agent requests, by card id. */
    private val requests = HashMap<String, Pair<Any, JSONObject>>()

    /** The text of the login card after "Authentication required" (-32000). */
    protected abstract val login: String

    override suspend fun begin() {
        // Also after an error: the composer must not stay in "Starting" (review KM-M-30).
        try {
            limited {
                val init = rpc.call(
                    "initialize",
                    JSONObject().put("protocolVersion", 1).put(
                        "clientCapabilities",
                        JSONObject().put("fs", JSONObject().put("readTextFile", false).put("writeTextFile", false)).put("terminal", false)
                            .put("elicitation", JSONObject().put("form", JSONObject())),
                    ).put("clientInfo", JSONObject().put("name", "automa").put("version", "1")),
                )
                version = init.optJSONObject("agentInfo")?.str("version").orEmpty()
                try {
                    val s = rpc.call("session/new", JSONObject().put("cwd", dir).put("mcpServers", JSONArray()))
                    session = s.str("sessionId")
                    config(s.optJSONArray("configOptions"))
                    modes(s.optJSONObject("modes"))
                    started()
                } catch (e: Rpc.Error) {
                    refused(e)
                }
            }
        } finally {
            update { it.copy(starting = false, session = session.ifEmpty { null }) }
        }
    }

    /** The session started. */
    protected open fun started() = Unit

    /** The agent refused to start a session. */
    protected open fun refused(e: Rpc.Error) = if (e.code == AUTH) update { it.copy(login = login) } else fail(e)

    override suspend fun receive(json: JSONObject) = rpc.receive(json)

    private suspend fun notify(method: String, p: JSONObject) {
        when (method) {
            "session/update" -> onUpdate(p.optJSONObject("update") ?: return)
            "\$/cancel_request" -> {
                val id = p.opt("requestId") ?: return
                requests.entries.firstOrNull { it.value.first == id }?.key?.let { card ->
                    requests.remove(card)
                    done(card)
                    rpc.refuse(id, -32800, "cancelled")
                }
            }
        }
    }

    private fun onUpdate(u: JSONObject) {
        when (u.str("sessionUpdate")) {
            "agent_message_chunk" -> chunk("msg", u, Entry::Text).also { entry ->
                // The plan is the text of the main agent, not a report of a sub-agent (review DS-L-82, research OC-15).
                if (u.optJSONObject("_meta")?.optJSONObject("opencode/child-session") == null) last = (entry as? Entry.Text)?.text.orEmpty()
            }
            "agent_thought_chunk" -> chunk("th", u, Entry::Thought)
            "user_message_chunk" -> chunk("user", u, Entry::User)
            "tool_call", "tool_call_update" -> {
                val id = u.str("toolCallId")
                val t = tools.getOrPut(id) { JSONObject() }
                u.keys().forEach { t.put(it, u.get(it)) }
                put("tool-$id") { tool("tool-$id", t) }
                // A finished tool gets no more updates: do not keep its data (file texts, review SEC-20).
                if (t.str("status") == "completed" || t.str("status") == "failed") tools.remove(id)
            }
            "available_commands_update" -> update { s ->
                s.copy(commands = u.optJSONArray("availableCommands").objects().map { Option(it.str("name"), it.str("name"), clean(it.str("description"))) })
            }
            "config_option_update" -> config(u.optJSONArray("configOptions"))
            "current_mode_update" -> update { it.copy(mode = u.str("currentModeId")) }
            "plan" -> put("plan") { Entry.Todos("plan", u.optJSONArray("entries").objects().map { todo(it.str("content"), it.str("status")) }) }
            "session_info_update" -> u.optJSONObject("_meta")?.optJSONObject("opencode/retry")?.let { retry ->
                note("Retry ${retry.optInt("attempt")}: ${retry.optJSONObject("error")?.str("message").orEmpty()}")
            }
        }
    }

    /**
     * Adds a text chunk to its row of the kind [kind]; returns the new entry. The row is the one of the message id.
     * Antigravity sends no message id (emulator test, 1.5.27 and 1.6.0): then the row is the newest row when it has the
     * same kind, else a new row. Thus the text after a tool or of the next turn comes below it, not in the first text
     * of the chat.
     */
    private fun chunk(kind: String, u: JSONObject, make: (String, String) -> Entry): Entry? {
        val content = u.optJSONObject("content") ?: return null
        if (content.str("type") != "text") return null
        val id = u.str("messageId")
        // "#" and "-": a row with no message id cannot get the key of a row with one.
        val key = if (id.isNotEmpty()) "$kind-$id" else flow.value.entries.lastOrNull()?.key?.takeIf { it.startsWith("$kind#") } ?: key("$kind#")
        val old = when (val entry = find(key)) {
            is Entry.Text -> entry.text
            is Entry.Thought -> entry.text
            is Entry.User -> entry.text
            else -> ""
        }
        // Antigravity starts the text after a tool with empty lines: a new row does not start with them.
        val text = grow(old, clean(content.str("text")).let { if (old.isEmpty()) it.trimStart('\n') else it })
        if (text.isEmpty()) return null
        return make(key, text).also { made -> put(key) { made } }
    }

    /** A tool card from the merged tool call (research OC-7). */
    private fun tool(key: String, t: JSONObject): Entry {
        val input = t.optJSONObject("rawInput") ?: JSONObject()
        val name = t.str("name")
        if (name == "todowrite" || (name.isEmpty() && t.str("title") == "todowrite")) {
            input.optJSONArray("todos")?.let { todos -> return Entry.Todos(key, todos.objects().map { todo(it.str("content"), it.str("status")) }) }
        }
        val kind = when (t.str("kind")) {
            "execute" -> Kind.Command
            "edit" -> Kind.Edit
            "read" -> Kind.Read
            "search" -> Kind.Search
            "fetch" -> Kind.Web
            "think" -> Kind.Task
            else -> Kind.Other
        }
        val content = t.optJSONArray("content").objects()
        val output = content.filter { it.str("type") == "content" }.joinToString("\n") { it.optJSONObject("content")?.str("text").orEmpty() }
        val diffs = content.filter { it.str("type") == "diff" }.map {
            Diff.of(Tools.short(it.str("path"), dir), clean(it.str("oldText")), clean(it.str("newText"))).files.first()
        }
        val meta = t.optJSONObject("rawOutput")?.optJSONObject("metadata")
        val patch = diffs.ifEmpty {
            meta?.str("diff")?.takeIf { it.isNotBlank() }?.let { listOf(Diff.unified(Tools.short(input.str("filePath"), dir), clean(it)).files.first()) }
                ?: meta?.optJSONArray("files").objects().map { Diff.unified(Tools.short(it.str("filePath"), dir), clean(it.str("patch"))).files.first() }
        }
        // Antigravity names the command "CommandLine".
        val command = input.str("command").ifEmpty { input.str("CommandLine") }
        return Entry.Tool(
            key, kind,
            clean(t.str("title").ifEmpty { name.ifEmpty { "Tool" } }).take(200),
            if (command.isNotEmpty()) "$ " + clean(command) else if (kind == Kind.Edit) null else Tools.text(input).takeIf { input.length() > 0 },
            clean(output).takeLast(OUTPUT).ifEmpty { null },
            patch.takeIf { it.isNotEmpty() }?.let(::Diff),
            when (t.str("status")) {
                "completed" -> Status.Done
                "failed" -> Status.Failed
                else -> Status.Running
            },
        )
    }

    private fun todo(text: String, status: String) = Todo(clean(text), when (status) {
        "completed" -> Todo.State.Done
        "in_progress" -> Todo.State.Running
        else -> Todo.State.Pending
    })

    /** The model, effort and mode pickers from `configOptions` (research OC-4, OC-12). */
    private fun config(options: JSONArray?) {
        val all = options.objects()
        fun pick(category: String, id: String) = all.firstOrNull { it.str("category") == category } ?: all.firstOrNull { it.str("id") == id }
        val model = pick("model", "model")
        val effort = pick("thought_level", "effort")
        val mode = pick("mode", "mode")
        ids = listOfNotNull(model?.let { Setting.Model to it.str("id") }, effort?.let { Setting.Effort to it.str("id") }, mode?.let { Setting.Mode to it.str("id") }).toMap()
        fun list(o: JSONObject?) = o?.optJSONArray("options").objects().map { Option(it.str("value"), clean(it.str("name")), clean(it.str("description"))) }
        update {
            it.copy(
                models = list(model), model = model?.str("currentValue")?.takeIf { v -> v != "unknown/unknown" } ?: it.model,
                efforts = list(effort), effort = effort?.str("currentValue") ?: it.effort,
                // With no mode option, the session modes stay ([modes]).
                modes = if (mode != null) list(mode) else it.modes, mode = mode?.str("currentValue") ?: it.mode,
            )
        }
    }

    /** The session modes of ACP (`modes`, `session/set_mode`), when no config option has the mode. */
    private fun modes(m: JSONObject?) {
        if (m == null || Setting.Mode in ids) return
        update {
            it.copy(
                modes = m.optJSONArray("availableModes").objects().map { o -> Option(o.str("id"), clean(o.str("name")), clean(o.str("description"))) },
                mode = m.str("currentModeId").ifEmpty { null } ?: it.mode,
            )
        }
    }

    private suspend fun request(id: Any, method: String, p: JSONObject) {
        val key = cardId(id)
        // A second request with an open id would take the place of the first: an answer must go to the request that its
        // card shows (review DS-L-11, KM-H-02).
        if (key in requests) {
            rpc.refuse(id, -32600, "The request id is in use")
            return
        }
        val card: Ask = when (method) {
            "session/request_permission" -> {
                val call = p.optJSONObject("toolCall") ?: JSONObject()
                val t = tools.getOrPut(call.str("toolCallId")) { JSONObject() }
                call.keys().forEach { t.put(it, call.get(it)) }
                val shown = tool("tool-${call.str("toolCallId")}", t) as? Entry.Tool
                Ask.Permission(
                    key, "Allow ${shown?.title ?: "this tool"}?", shown?.input, shown?.diff,
                    p.optJSONArray("options").objects().map {
                        Choice(
                            it.str("optionId"), clean(it.str("name")),
                            when (it.str("kind")) {
                                "allow_once" -> Choice.Kind.Allow
                                "allow_always" -> Choice.Kind.Always
                                else -> Choice.Kind.Deny
                            },
                        )
                    },
                )
            }
            "elicitation/create" -> {
                val questions = if (p.str("mode", "form") == "form") Forms.questions(p.optJSONObject("requestedSchema") ?: JSONObject()) else emptyList()
                if (questions.isEmpty()) {
                    rpc.reply(id, JSONObject().put("action", "decline"))
                    return
                }
                Ask.Questions(key, questions)
            }
            // opencode 1.x writes an approved edit itself and also sends it here: write nothing (research OC-8).
            "fs/write_text_file" -> {
                rpc.reply(id, JSONObject.NULL)
                return
            }
            else -> {
                rpc.refuse(id, -32601, "Method not found")
                return
            }
        }
        requests[key] = id to p.put("method", method)
        ask(card)
    }

    override suspend fun answer(ask: Ask, answer: Answer) = act {
        if (local(ask, answer)) return@act
        val (id, p) = requests.remove(ask.id) ?: return@act done(ask.id)
        done(ask.id)
        rpc.reply(id, result(p, answer))
    }

    /** Answers a card of the app, not of the agent (the plan card of opencode). False for an agent request. */
    protected open suspend fun local(ask: Ask, answer: Answer): Boolean = false

    private fun result(p: JSONObject, answer: Answer): JSONObject = when (p.str("method")) {
        "session/request_permission" -> JSONObject().put(
            "outcome",
            if (answer is Answer.Pick) JSONObject().put("outcome", "selected").put("optionId", answer.choice.id) else JSONObject().put("outcome", "cancelled"),
        )
        else -> if (answer is Answer.Replies) {
            JSONObject().put("action", "accept").put("content", Forms.content(p.optJSONObject("requestedSchema") ?: JSONObject(), answer.replies))
        } else {
            JSONObject().put("action", "decline")
        }
    }

    override suspend fun send(text: String) = act { prompt(text) }

    /** False when [text] must not go to the agent (a note tells why). */
    protected open fun accepts(text: String) = true

    protected suspend fun prompt(text: String) {
        if (!accepts(text)) return
        add(Entry.User(key("user"), text))
        update { it.copy(busy = true) }
        last = ""
        try {
            val r = rpc.call(
                "session/prompt",
                JSONObject().put("sessionId", session).put("prompt", JSONArray().put(JSONObject().put("type", "text").put("text", text))),
            )
            val reason = r.str("stopReason")
            when (reason) {
                "cancelled" -> note("Stopped.")
                "max_tokens" -> note("The answer reached the length limit.", error = true)
                "refusal" -> note("The model refused to answer.", error = true)
            }
            turns++
            ended(reason)
        } catch (e: Rpc.Error) {
            if (e.code == AUTH) update { it.copy(login = login) } else fail(e)
        } finally {
            update { it.copy(busy = false) }
        }
    }

    /** A turn ended with the stop reason [reason]. */
    protected open fun ended(reason: String) = Unit

    override suspend fun interrupt() = act {
        rpc.notify("session/cancel", JSONObject().put("sessionId", session))
        // The ACP spec: the client answers each open permission request with "cancelled" (research OC-11).
        requests.toList().forEach { (card, request) ->
            requests.remove(card)
            done(card)
            rpc.reply(request.first, result(request.second, Answer.Dismiss).let { r ->
                if (request.second.str("method") == "session/request_permission") r else JSONObject().put("action", "cancel")
            })
        }
    }

    override suspend fun select(setting: Setting, id: String) = act { set(setting, id) }

    /** Sets a config option, or the session mode when no config option has the mode. */
    protected suspend fun set(setting: Setting, value: String) {
        val option = ids[setting]
        if (option != null) {
            val r = rpc.call("session/set_config_option", JSONObject().put("sessionId", session).put("configId", option).put("value", value))
            config(r.optJSONArray("configOptions"))
        } else if (setting == Setting.Mode && flow.value.modes.isNotEmpty()) {
            rpc.call("session/set_mode", JSONObject().put("sessionId", session).put("modeId", value))
            update { it.copy(mode = value) }
        }
    }

    override fun closed() = rpc.close()

    private companion object {
        /** "Authentication required" (ACP). */
        const val AUTH = -32000
        const val OUTPUT = 20_000
    }
}
