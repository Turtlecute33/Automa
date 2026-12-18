package app.automa.env

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

/**
 * The only network code of the app (DESIGN §8): HTTPS GETs. A file stays only if its SHA-256 (or SHA-512) is correct;
 * a text (the release data for the update) has a size limit. HttpsURLConnection follows redirects only from https to
 * https.
 */
object Download {
    /** [sha] is the hex SHA-256 or SHA-512 of the file: its length tells which one (Antigravity gives only SHA-512). */
    suspend fun fetch(url: String, to: File, sha: String, maxBytes: Long, progress: (Float) -> Unit) =
        withContext(Dispatchers.IO) {
            val part = File(to.path + ".part")
            val algorithm = when (sha.length) {
                64 -> "SHA-256"
                128 -> "SHA-512"
                else -> throw IOException("No checksum for the file")
            }
            val digest = MessageDigest.getInstance(algorithm)
            val connection = open(url)
            try {
                val total = connection.contentLengthLong
                if (total > maxBytes) throw IOException("File too large")
                var done = 0L
                connection.inputStream.use { input ->
                    // A new file only: a guest program can put a link or a FIFO at this path (an agent download is in the
                    // guest /tmp). A write through a link goes out of the guest, and a FIFO waits for ever.
                    Files.deleteIfExists(part.toPath())
                    Files.newOutputStream(part.toPath(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use { out ->
                        val buf = ByteArray(256 shl 10)
                        while (true) {
                            ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            done += n
                            if (done > maxBytes) throw IOException("File too large")
                            digest.update(buf, 0, n)
                            out.write(buf, 0, n)
                            if (total > 0) progress(done.toFloat() / total)
                        }
                    }
                }
                if (total >= 0 && done != total) throw IOException("Download incomplete")
                if (hex(digest.digest()) != sha) throw IOException("The file is not the expected file ($algorithm)")
                if (!part.renameTo(to)) throw IOException("Cannot save the file")
            } finally {
                connection.disconnect()
                part.delete()
            }
        }

    /** A small UTF-8 text, at most [maxBytes]. With [headers] (a key), no redirects, so the key goes to no other host. */
    suspend fun text(url: String, maxBytes: Int, headers: Map<String, String> = emptyMap()): String = withContext(Dispatchers.IO) {
        val connection = open(url, headers)
        try {
            val out = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buf = ByteArray(16 shl 10)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (out.size() + n > maxBytes) throw IOException("File too large")
                    out.write(buf, 0, n)
                }
            }
            out.toString(Charsets.UTF_8)
        } finally {
            connection.disconnect()
        }
    }

    /** Connects and checks the answer: HTTPS also after redirects, and HTTP 200. */
    private fun open(url: String, headers: Map<String, String> = emptyMap()): HttpsURLConnection {
        val connection = URI(url).toURL().openConnection() as HttpsURLConnection
        try {
            connection.connectTimeout = 30_000
            connection.readTimeout = 45_000
            connection.setRequestProperty("User-Agent", "Automa")
            if (headers.isNotEmpty()) connection.instanceFollowRedirects = false
            headers.forEach(connection::setRequestProperty)
            val code = connection.responseCode
            if (connection.url.protocol != "https") throw IOException("Refused a redirect to an insecure address")
            if (code != 200) throw IOException("Server answered HTTP $code")
            return connection
        } catch (e: Exception) {
            connection.disconnect()
            throw e
        }
    }

    fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
}
