package dev.androix.app.runtime

import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class DebianImage(val arch: String, val sha256: String, val size: Long)

object DebianDownload {
    fun verified(image: DebianImage, file: File): Boolean {
        if (!file.isFile || file.length() != image.size) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(65536)
            while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == image.sha256
    }
    // Official Docker Library Debian bookworm-slim, resolved 2026-12-08. One rootfs layer per architecture.
    val arm64 = DebianImage("arm64", "7f1aa0b5c351d0542b2066749ed47608e5873bcdd1fd14f4df6f0a05cac02f8e", 28144305)
    val amd64 = DebianImage("amd64", "b1dd3d113aab1041fd80cc61d9db7ffbc058f756bf46fc149a0d9aa8b85935f4", 28247960)

    private fun connection(url: String, token: String? = null): HttpURLConnection {
        require(URL(url).protocol == "https")
        return (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000; readTimeout = 20000; instanceFollowRedirects = false
            setRequestProperty("User-Agent", "DroidDesk/0.8")
            if (token != null) setRequestProperty("Authorization", "Bearer $token")
        }
    }
    fun fetch(image: DebianImage, output: File, cancelled: () -> Boolean, progress: (Float) -> Unit) {
        val auth = connection("https://auth.docker.io/token?service=registry.docker.io&scope=repository:library/debian:pull")
        val token = try {
            check(auth.responseCode == 200) { "Registry authentication failed (${auth.responseCode})" }
            JSONObject(auth.inputStream.bufferedReader().use { it.readText() }).getString("token")
        } finally { auth.disconnect() }
        download(image, output, cancelled, progress, "https://registry-1.docker.io/v2/library/debian/blobs/sha256:${image.sha256}", token)
    }
    internal fun download(image: DebianImage, output: File, cancelled: () -> Boolean, progress: (Float) -> Unit,
                          source: String, token: String? = null) {
        var url = source
        var conn: HttpURLConnection? = null
        for (hop in 0..5) {
            check(!cancelled()) { "Cancelled" }
            conn = connection(url, if (URL(url).host == "registry-1.docker.io") token else null)
            if (conn.responseCode in listOf(301, 302, 303, 307, 308)) {
                val next = conn.getHeaderField("Location") ?: error("Missing redirect")
                url = URL(URL(url), next).toString()
                conn.disconnect(); conn = null
            } else break
        }
        val download = conn ?: error("Too many redirects")
        try {
            check(download.responseCode == 200) { "Download failed (${download.responseCode}); try again later" }
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            var last = 0L
            download.inputStream.buffered().use { input ->
                output.outputStream().buffered().use { target ->
                    val buffer = ByteArray(65536)
                    while (true) {
                        check(!cancelled()) { "Cancelled" }
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        check(total <= image.size) { "Image is larger than its pinned size" }
                        digest.update(buffer, 0, read); target.write(buffer, 0, read)
                        if (total - last >= 262144) { progress(total.toFloat() / image.size); last = total }
                    }
                }
            }
            check(total == image.size) { "Incomplete download" }
            val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            check(actual == image.sha256) { "SHA-256 verification failed; image rejected" }
            progress(1f)
        } finally { download.disconnect() }
    }
}
