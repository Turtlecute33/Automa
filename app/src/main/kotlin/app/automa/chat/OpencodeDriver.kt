package app.automa.chat

import java.security.SecureRandom
import java.util.Base64

/**
 * opencode through the Agent Client Protocol (`opencode acp`, research OC-1 to OC-17). opencode 1.x has no question
 * tool in ACP: the model then asks in its text. A plan of Plan mode ends with a local plan card.
 */
class OpencodeDriver(dir: String, @Suppress("unused") private val guest: Guest) : AcpDriver(dir) {
    /** opencode 1.x opens a server on a loopback port with no password, unless this is set (research OC-2). */
    private val password = ByteArray(32).also(SecureRandom()::nextBytes).let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }

    override val login = "The TFF key is missing or not valid. Add TFF_API_KEY in Settings → API keys, then start a new chat."

    override fun command() = listOf("opencode", "acp")

    override fun environment() = mapOf("OPENCODE_SERVER_PASSWORD" to password)

    override fun started() {
        if (flow.value.model == null) update { it.copy(login = NO_MODEL) }
    }

    override fun refused(e: Rpc.Error) = if ("model" in (e.message ?: "")) update { it.copy(login = NO_MODEL) } else super.refused(e)

    override fun ended(reason: String) {
        // Only a plan that came to its end: after a Stop, a Reject, the length limit or a refusal, the text is not a full
        // plan (Codex also asks only after a completed turn).
        if (flow.value.mode == "plan" && last.isNotBlank() && reason !in STOPPED) {
            ask(
                Ask.Plan(
                    PLAN, last,
                    listOf(Choice("build", "Yes, switch to Build and do the plan", Choice.Kind.Allow), Choice("stay", "No, keep planning", Choice.Kind.Deny)),
                    feedback = false,
                ),
            )
        }
    }

    override suspend fun local(ask: Ask, answer: Answer): Boolean {
        if (ask.id != PLAN) return false
        val build = (answer as? Answer.Pick)?.choice?.id == "build"
        // The card closes after the mode change: an agent with no card is free, and a message of the queue went first.
        try {
            if (build) set(Setting.Mode, "build")
        } finally {
            done(PLAN)
        }
        if (build) prompt("Do the plan.")
        return true
    }

    override fun terminal() = if (turns > 0 && safe(session)) "opencode --session $session" else null

    private companion object {
        const val PLAN = "plan"
        val STOPPED = setOf("cancelled", "max_tokens", "refusal")
        const val NO_MODEL = "opencode has no model. Add TFF_API_KEY in Settings → API keys, then start a new chat."
    }
}
