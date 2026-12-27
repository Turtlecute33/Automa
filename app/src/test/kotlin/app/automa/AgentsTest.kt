package app.automa

import app.automa.env.Agent
import app.automa.env.Agents
import app.automa.env.Env
import app.automa.env.Pins
import app.automa.env.Setup
import app.automa.term.Links
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The agent downloads (DESIGN §3) and the links from guest programs (DESIGN §5). Made-up data. */
class AgentsTest {
    private val sha = "a".repeat(64)

    @Test
    fun claudeManifest() {
        val json = """{"version": "9.9.9", "platforms": {
            "linux-arm64": {"checksum": "${"b".repeat(64)}"},
            "${Pins.CLAUDE_PLATFORM}": {"binary": "claude", "checksum": "$sha", "size": 1}}}"""
        assertEquals(sha, Agents.checksum(json))
        assertFailsWith<IOException> { Agents.checksum("""{"platforms": {"${Pins.CLAUDE_PLATFORM}": {"checksum": "XYZ"}}}""") }
        assertFailsWith<IOException> { Agents.checksum("""{"platforms": {}}""") }
        assertFailsWith<IOException> { Agents.checksum("<html>") }
    }

    @Test
    fun codexRelease() {
        fun json(tag: String, name: String = Pins.CODEX_ASSET) =
            """{"tag_name": "$tag", "prerelease": false, "assets": [{"name": "$name", "digest": "sha256:$sha"}]}"""
        assertEquals(Setup.Release("0.170.0", sha), Setup.release(json("rust-v0.170.0"), Pins.CODEX_ASSET, "rust-v"))
        assertNull(Setup.release(json("v0.170.0"), Pins.CODEX_ASSET, "rust-v"))
        assertNull(Setup.release(json("rust-v0.170.0-alpha.1"), Pins.CODEX_ASSET, "rust-v"))
        assertNull(Setup.release(json("rust-v0.170.0", "codex-x86_64-unknown-linux-musl.zst"), Pins.CODEX_ASSET, "rust-v"))
    }

    @Test
    fun antigravityManifest() {
        fun json(version: String = Pins.AGY_VERSION, url: String = Pins.AGY_URL, sha512: String = Pins.AGY_SHA512) =
            """{"version": "$version", "url": "$url", "sha512": "$sha512"}"""
        // The pin is a release from the manifest of Google.
        assertEquals(Agents.pinned(Agent.Antigravity), Agents.agy(json()))
        // The link must be the Android arm64 file of the same version in Google storage.
        assertFailsWith<IOException> { Agents.agy(json(version = "1.6.5")) }
        assertFailsWith<IOException> { Agents.agy(json(url = Pins.AGY_URL.replace("android-arm/cli_android_arm64", "linux-arm/cli_linux_arm64"))) }
        assertFailsWith<IOException> { Agents.agy(json(url = Pins.AGY_URL.replace("storage.googleapis.com", "storage.example.com"))) }
        assertFailsWith<IOException> { Agents.agy(json(url = Pins.AGY_URL.replace("${Pins.AGY_VERSION}-", "${Pins.AGY_VERSION}-1/../"))) }
        assertFailsWith<IOException> { Agents.agy(json(sha512 = sha)) }
        assertFailsWith<IOException> { Agents.agy("<html>") }
    }

    @Test
    fun antigravityServerToken() {
        // The local server of Antigravity refuses other apps only with this token: 32 random bytes (review SEC-26).
        assertTrue(Regex("[A-Za-z0-9_-]{43}").matches(Env.GUEST.getValue("ANTIGRAVITY_SERVER_CSRF_TOKEN")))
        // With the logo, the code field of the login is below the screen of a phone (emulator test, 1.5.27).
        assertEquals("true", Env.GUEST["AGY_CLI_HIDE_LOGO"])
    }

    @Test
    fun links() {
        assertEquals("https://example.org/login?x=1", Links.parse("https://example.org/login?x=1\n"))
        assertNull(Links.parse("http://example.org/"))
        assertNull(Links.parse("file:///etc/passwd"))
        assertNull(Links.parse("https://"))
        assertNull(Links.parse("https://example.org/a b"))
        assertNull(Links.parse("https://example.org/\u001b[2J"))
        assertNull(Links.parse("https://example.org/\nhttps://other.example/"))
        assertNull(Links.parse("https://example.org/" + "x".repeat(5000)))
        // The host on the screen must be the host that the browser opens.
        assertNull(Links.parse("https:///evil.example/login"))
        assertNull(Links.parse("https://\\evil.example/login"))
        assertNull(Links.parse("https://github.com@evil.example/"))
        assertNull(Links.parse("https://\u0430pple.com/"))
        assertNull(Links.parse("https://evil.example\u202E/moc.buhtig"))
        assertEquals("https://xn--pple-43d.com:8443/a?b#c", Links.parse("https://xn--pple-43d.com:8443/a?b#c"))
    }
}
