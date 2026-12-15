package `in`.cashlessconsumer.zowidgets

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Talks to the Zo Computer REST surface: GET /api/widgets and GET /api/widgets/{slug}. */
object WidgetApi {
    data class Entry(val slug: String, val title: String) {
        override fun toString(): String = if (title.isBlank() || title == slug) slug else "$slug — $title"
    }

    fun list(base: String, token: String): List<Entry> = parseList(listRaw(base, token))

    fun listRaw(base: String, token: String): String = get(join(base, "/api/widgets"), token)

    fun parseList(body: String): List<Entry> {
        val arr = JSONObject(body).optJSONArray("widgets") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val slug = o.optString("slug").trim()
            if (slug.isEmpty()) null else Entry(slug, o.optString("title"))
        }
    }

    fun fetchRaw(base: String, token: String, slug: String): String =
        get(join(base, "/api/widgets/$slug"), token)

    private fun join(base: String, path: String) = base.trim().trimEnd('/') + path

    private fun get(url: String, token: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "GET"
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            conn.setRequestProperty("X-Zo-Widget-Token", token.trim())
            conn.setRequestProperty("Authorization", "Bearer ${token.trim()}")
            conn.setRequestProperty("Accept", "application/json")
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                throw IOException("HTTP $code: " + body.replace(Regex("\\s+"), " ").take(120))
            }
            if (body.isBlank()) throw IOException("empty response")
            return body
        } finally {
            conn.disconnect()
        }
    }
}
