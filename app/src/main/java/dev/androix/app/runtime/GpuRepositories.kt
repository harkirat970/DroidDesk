package dev.androix.app.runtime

import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class GpuReleaseAsset(val name: String, val url: String, val sha256: String, val size: Long)
object GpuRepositories {
    fun repository(value: String): String {
        val repo = value.trim().removePrefix("https://github.com/").trimEnd('/').removeSuffix(".git")
        require(Regex("[A-Za-z0-9][A-Za-z0-9_.-]*/[A-Za-z0-9][A-Za-z0-9_.-]*").matches(repo)) { "Enter owner/repository or its GitHub URL" }
        return repo
    }
    private fun open(address: String): HttpURLConnection {
        var url = URL(address)
        repeat(6) {
            require(url.protocol == "https" && url.userInfo == null) { "Only HTTPS downloads are supported" }
            val connection = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false; connectTimeout = 20000; readTimeout = 30000
                setRequestProperty("User-Agent", "DroidDesk/0.8")
            }
            if (connection.responseCode in listOf(301,302,303,307,308)) {
                val next = connection.getHeaderField("Location") ?: error("Missing redirect")
                url = URL(url, next); connection.disconnect()
            } else {
                if (connection.responseCode != 200) { val code = connection.responseCode; connection.disconnect(); error("GitHub returned $code. Try again later or import a local file.") }
                return connection
            }
        }
        error("Too many download redirects")
    }
    fun releases(repo: String): List<GpuReleaseAsset> {
        val conn = open("https://api.github.com/repos/${repository(repo)}/releases?per_page=5")
        val body = try { conn.inputStream.use { input ->
            val out = java.io.ByteArrayOutputStream(); val buffer = ByteArray(8192)
            while (true) { val n = input.read(buffer); if (n < 0) break; require(out.size() + n <= 2 * 1024 * 1024) { "Release list too large" }; out.write(buffer,0,n) }
            out.toByteArray()
        } } finally { conn.disconnect() }
        require(body.size <= 2 * 1024 * 1024) { "Release list too large" }
        val releases = JSONArray(body.toString(Charsets.UTF_8)); val result = mutableListOf<GpuReleaseAsset>()
        for (i in 0 until releases.length()) {
            val release = releases.getJSONObject(i); if (release.optBoolean("draft")) continue
            val assets = release.getJSONArray("assets")
            for (j in 0 until assets.length()) {
                val asset = assets.getJSONObject(j); val name = asset.getString("name")
                if ((name.endsWith(".zip",true) || name.endsWith(".so",true)) && asset.getLong("size") in 64..GpuDriverPackage.LIMIT)
                    result += GpuReleaseAsset(name, asset.getString("browser_download_url"), asset.optString("digest", "").removePrefix("sha256:").takeIf { Regex("[0-9a-fA-F]{64}").matches(it) }.orEmpty(), asset.getLong("size"))
            }
        }
        return result.take(40)
    }
    fun download(asset: GpuReleaseAsset, file: File) {
        require(URL(asset.url).host == "github.com") { "Expected a GitHub release download" }
        val conn = open(asset.url)
        try { conn.inputStream.use { GpuDriverPackage.copyBounded(it, file) } } finally { conn.disconnect() }
        require(file.length() == asset.size) { "Incomplete driver download" }
    }
}
