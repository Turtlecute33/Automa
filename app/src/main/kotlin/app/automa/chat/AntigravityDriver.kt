package app.automa.chat

import org.json.JSONObject

/**
 * Antigravity (the Antigravity CLI of Google) through the Agent Client Protocol (`agy acp`). `agy acp` loads the hooks,
 * MCP servers, plugins and rules of the folder (`.agents/`, `AGENTS.md`) also when the user did not trust it (Antigravity
 * CLI issues 1449 and 1693). Thus it starts only in the home folder and in a folder that the user trusted in the
 * terminal UI.
 */
class AntigravityDriver(dir: String, private val guest: Guest) : AcpDriver(dir) {
    override val login = "Antigravity is not logged in. Log in in the terminal, then start a new chat."

    // No telemetry from the chat (DESIGN §8).
    override fun command() = listOf("agy", "acp", "--disable-telemetry")

    override suspend fun prepare(): Boolean {
        if (home || trusted(guest.read(SETTINGS, 1 shl 20), dir)) return true
        update { it.copy(login = UNTRUSTED) }
        end("Antigravity did not start.")
        return false
    }

    override fun terminal() = if (turns > 0 && safe(session)) "agy --conversation $session" else null

    companion object {
        private const val SETTINGS = "/root/.gemini/antigravity-cli/settings.json"
        private const val UNTRUSTED = "Antigravity does not trust this folder yet. Its chat would load the hooks and MCP servers " +
            "of the repository (.agents/) with no question, and they can start programs. Open the terminal, answer the trust " +
            "question, then start a new chat."

        /** Trust from the settings of Antigravity (`trustedWorkspaces`): only the folder itself, as Antigravity does. */
        fun trusted(settings: String?, dir: String): Boolean {
            // Antigravity also reads a file with a byte order mark.
            val list = settings?.let { runCatching { JSONObject(it.removePrefix("\uFEFF")).optJSONArray("trustedWorkspaces") }.getOrNull() } ?: return false
            return list.strings().any { it.removePrefix("file://").removeSuffix("/") == dir }
        }
    }
}
