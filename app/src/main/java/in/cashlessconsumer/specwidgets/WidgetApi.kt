package `in`.cashlessconsumer.specwidgets

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Talks to any widget-spec server:
 *   GET  {base}/widgets        → {"widgets":[{"slug":"…","title":"…"}]}
 *   GET  {base}/widgets/{slug} → one spec JSON
 *   PUT  {base}/widgets/{slug} → upload a spec built on the phone
 *   POST {base}/build          → prompt → spec JSON (agent-backed, may take a while)
 *
 * The token is optional; when present it is sent as `X-Widget-Token` and `Authorization: Bearer`.
 */
object WidgetApi {
    data class Entry(val slug: String, val title: String) {
        override fun toString(): String = if (title.isBlank() || title == slug) slug else "$slug — $title"
    }

    fun list(base: String, token: String?): List<Entry> = parseList(listRaw(base, token))

    fun listRaw(base: String, token: String?): String = request("GET", join(base, "/widgets"), token, null)

    fun parseList(body: String): List<Entry> {
        val arr = JSONObject(body).optJSONArray("widgets") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val slug = o.optString("slug").trim()
            if (slug.isEmpty()) null else Entry(slug, o.optString("title"))
        }
    }

    fun fetchRaw(base: String, token: String?, slug: String, query: String? = null): String {
        val q = query?.trim().orEmpty()
        val suffix = if (q.isEmpty()) "" else if (q.startsWith("?")) q else "?$q"
        return request("GET", join(base, "/widgets/$slug") + suffix, token, null)
    }

    /**
     * Turns the stored per-widget input object (key → array of strings) into a URL query string.
     * Repeated params for list inputs: `stop=Guindy&stop=Saidapet&limit=3`.
     */
    fun queryFromInputs(inputsJson: String?): String {
        if (inputsJson.isNullOrBlank()) return ""
        val o = try { JSONObject(inputsJson) } catch (e: Exception) { return "" }
        val parts = mutableListOf<String>()
        val keys = o.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val values = when (val v = o.opt(key)) {
                is JSONArray -> (0 until v.length()).mapNotNull { v.optString(it).trim().ifEmpty { null } }
                is String -> listOf(v.trim()).filter { it.isNotEmpty() }
                else -> emptyList()
            }
            for (value in values) {
                parts += URLEncoder.encode(key, "UTF-8") + "=" + URLEncoder.encode(value, "UTF-8")
            }
        }
        return parts.joinToString("&")
    }

    fun putRaw(base: String, token: String?, slug: String, specJson: String): String =
        request("PUT", join(base, "/widgets/$slug"), token, specJson)

    data class BuildResult(val slug: String, val model: String, val specJson: String)

    fun buildRaw(base: String, token: String?, body: String): String =
        request("POST", join(base, "/build"), token, body, readTimeoutMs = 180_000)

    /** Parses the /build response; returns null when the server did not include a spec object. */
    fun parseBuild(body: String): BuildResult? {
        return try {
            val o = JSONObject(body)
            val spec = o.optJSONObject("spec") ?: return null
            val slug = o.optString("slug").trim()
            BuildResult(
                slug = slug,
                model = o.optString("model").trim(),
                specJson = spec.toString(),
            )
        } catch (e: Exception) {
            null
        }
    }

    private fun join(base: String, path: String) = base.trim().trimEnd('/') + path

    private fun request(method: String, url: String, token: String?, body: String?, readTimeoutMs: Int = 10_000): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 10_000
            conn.readTimeout = readTimeoutMs
            val clean = token?.trim().orEmpty()
            if (clean.isNotEmpty()) {
                conn.setRequestProperty("X-Widget-Token", clean)
                conn.setRequestProperty("Authorization", "Bearer $clean")
            }
            conn.setRequestProperty("Accept", "application/json")
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                throw IOException("HTTP $code: " + response.replace(Regex("\\s+"), " ").take(120))
            }
            if (response.isBlank() && body != null) return response
            return response
        } finally {
            conn.disconnect()
        }
    }
}
