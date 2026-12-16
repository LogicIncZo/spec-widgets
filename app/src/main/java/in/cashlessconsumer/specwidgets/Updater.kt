package `in`.cashlessconsumer.specwidgets

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * In-app update check against GitHub Releases. The latest release's
 * `spec-widgets-latest.apk` asset is compared by version name with the installed package.
 */
object Updater {
    private const val API = "https://api.github.com/repos/LogicIncZo/spec-widgets/releases/latest"
    private const val ASSET_NAME = "spec-widgets-latest.apk"

    data class Release(val versionName: String, val notes: String, val apkUrl: String)

    fun installedVersion(ctx: Context): String = try {
        @Suppress("DEPRECATION")
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        info.versionName ?: "0"
    } catch (e: Exception) {
        "0"
    }

    /** Compares dotted version names (`0.5.0` vs `0.4.1`); a leading `v` is ignored. */
    fun isNewer(remote: String, installed: String): Boolean {
        fun parts(v: String) =
            v.trim().removePrefix("v").removePrefix("V").substringBefore("-")
                .split(".").map { it.toIntOrNull() ?: 0 }
        val a = parts(remote)
        val b = parts(installed)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** Returns the newest release if it is newer than the installed app, otherwise null. */
    fun check(ctx: Context): Release? {
        val body = getText(API)
        val o = JSONObject(body)
        val tag = o.optString("tag_name").trim()
        val version = tag.removePrefix("v").removePrefix("V")
        if (version.isBlank() || !isNewer(version, installedVersion(ctx))) return null

        val assets = o.optJSONArray("assets") ?: JSONArray()
        var url: String? = null
        var apkFallback: String? = null
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            val name = a.optString("name")
            val dl = a.optString("browser_download_url")
            if (dl.isBlank()) continue
            if (name == ASSET_NAME) {
                url = dl
                break
            }
            if (apkFallback == null && name.endsWith(".apk", ignoreCase = true)) apkFallback = dl
        }
        val apkUrl = url ?: apkFallback ?: return null
        return Release(version, o.optString("body").trim(), apkUrl)
    }

    /** Downloads the APK into [dir] as update.apk, following redirects. */
    fun download(url: String, dir: File): File {
        var current = url
        repeat(6) {
            val conn = URL(current).openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 15_000
            conn.readTimeout = 60_000
            conn.setRequestProperty("User-Agent", "SpecWidgets")
            conn.setRequestProperty("Accept", "application/octet-stream")
            try {
                val code = conn.responseCode
                if (code in 301..308) {
                    val loc = conn.getHeaderField("Location") ?: throw IOException("redirect without Location")
                    current = URL(URL(current), loc).toString()
                    return@repeat
                }
                if (code !in 200..299) throw IOException("HTTP $code")
                dir.mkdirs()
                val tmp = File(dir, "update.apk.tmp")
                conn.inputStream.use { input -> tmp.outputStream().use { output -> input.copyTo(output) } }
                val out = File(dir, "update.apk")
                if (out.exists()) out.delete()
                if (!tmp.renameTo(out)) {
                    tmp.copyTo(out, overwrite = true)
                    tmp.delete()
                }
                return out
            } finally {
                conn.disconnect()
            }
        }
        throw IOException("too many redirects")
    }

    private fun getText(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 15_000
        conn.setRequestProperty("User-Agent", "SpecWidgets")
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw IOException("HTTP $code: " + body.replace(Regex("\\s+"), " ").take(120))
            return body
        } finally {
            conn.disconnect()
        }
    }
}
