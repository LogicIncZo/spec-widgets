package `in`.cashlessconsumer.specwidgets

import org.json.JSONArray
import org.json.JSONObject

enum class Tone {
    DEFAULT, MUTED, GOOD, WARN, BAD;

    companion object {
        fun of(raw: String?): Tone = when (raw?.trim()?.lowercase()) {
            "muted" -> MUTED
            "good", "ok" -> GOOD
            "warn", "warning" -> WARN
            "bad", "error" -> BAD
            else -> DEFAULT
        }
    }
}

sealed class Block {
    data class Big(val value: String, val label: String?) : Block()
    data class Line(val text: String, val tone: Tone, val bold: Boolean) : Block()
    data class Progress(val label: String, val pct: Int, val text: String?, val tone: Tone?) : Block()
    data class Row(val key: String, val value: String, val tone: Tone) : Block()
    data object Divider : Block()
    data class Note(val text: String, val tone: Tone) : Block()
}

data class InputSpec(
    val key: String,
    val label: String,
    val type: String,
    val hint: String?,
    val options: List<String>,
    val default: String?,
    val required: Boolean = false,
) {
    val isList: Boolean get() = type == "list"
}

/**
 * A widget rendered entirely from data: a server or the on-phone editor writes the spec JSON, the phone draws it.
 *
 * Nothing here depends on Android, so the parser is unit-testable on the JVM.
 */
data class WidgetSpec(
    val slug: String,
    val version: Int,
    val title: String,
    val tapUrl: String?,
    val updatedAt: String?,
    val blocks: List<Block>,
    val inputs: List<InputSpec> = emptyList(),
)

object WidgetSpecParser {
    const val MAX_BLOCKS = 30
    const val MAX_INPUTS = 12

    private val SLUG = Regex("^[a-z0-9][a-z0-9-]{0,47}$")
    private val INPUT_KEY = Regex("^[a-z0-9_][a-z0-9_-]{0,31}$")
    private val INPUT_TYPES = setOf("text", "list", "choice", "toggle")
    private val HTTP = Regex("^https?://", RegexOption.IGNORE_CASE)

    fun parse(raw: String, fallbackSlug: String = "widget"): WidgetSpec {
        val o = JSONObject(raw)
        val slug = o.optString("slug").trim().let { if (SLUG.matches(it)) it else fallbackSlug }
        val title = cut(o.optString("title"), 60).ifEmpty { slug }
        val tap = o.optString("tap_url").trim().takeIf { HTTP.containsMatchIn(it) }
        return WidgetSpec(
            slug = slug,
            version = o.optInt("version", 1),
            title = title,
            tapUrl = tap,
            updatedAt = o.optString("updated_at").trim().ifEmpty { null },
            blocks = blocks(o.optJSONArray("blocks")),
            inputs = inputs(o.optJSONArray("inputs")),
        )
    }

    private fun inputs(arr: JSONArray?): List<InputSpec> {
        val out = mutableListOf<InputSpec>()
        if (arr == null) return out
        for (i in 0 until arr.length()) {
            if (out.size >= MAX_INPUTS) break
            val o = arr.optJSONObject(i) ?: continue
            val key = o.optString("key").trim()
            if (!INPUT_KEY.matches(key)) continue
            val type = o.optString("type").trim().lowercase().let {
                if (it in INPUT_TYPES) it else "text"
            }
            val opts = mutableListOf<String>()
            val oa = o.optJSONArray("options")
            if (oa != null) for (j in 0 until oa.length()) {
                if (opts.size >= 20) break
                val v = cut(oa.optString(j), 40)
                if (v.isNotEmpty()) opts += v
            }
            val def = cut(o.optString("default"), 120).ifEmpty { null }
            out += InputSpec(
                key = key,
                label = cut(o.optString("label"), 40).ifEmpty { key },
                type = type,
                hint = cut(o.optString("hint"), 120).ifEmpty { null },
                options = opts,
                default = def,
                required = o.optBoolean("required", false),
            )
        }
        return out
    }

    fun tryParse(raw: String?, fallbackSlug: String = "widget"): WidgetSpec? =
        if (raw.isNullOrBlank()) null else try { parse(raw, fallbackSlug) } catch (e: Exception) { null }

    private fun blocks(arr: JSONArray?): List<Block> {
        val out = mutableListOf<Block>()
        if (arr == null) return out
        for (i in 0 until arr.length()) {
            if (out.size >= MAX_BLOCKS) break
            val b = arr.optJSONObject(i) ?: continue
            when (b.optString("type").trim().lowercase()) {
                "big" -> {
                    val v = cut(b.optString("value"), 24)
                    if (v.isNotEmpty()) out += Block.Big(v, cut(b.optString("label"), 60).ifEmpty { null })
                }
                "line" -> {
                    val t = cut(b.optString("text"), 180)
                    if (t.isNotEmpty()) out += Block.Line(t, Tone.of(b.optString("tone")), b.optBoolean("bold", false))
                }
                "progress" -> out += Block.Progress(
                    label = cut(b.optString("label"), 40),
                    pct = Math.round(b.optDouble("value", 0.0)).toInt().coerceIn(0, 100),
                    text = cut(b.optString("text"), 16).ifEmpty { null },
                    tone = Tone.of(b.optString("tone")).takeIf { it != Tone.DEFAULT },
                )
                "rows" -> {
                    val ra = b.optJSONArray("rows") ?: JSONArray()
                    for (j in 0 until ra.length()) {
                        if (out.size >= MAX_BLOCKS) break
                        val r = ra.optJSONObject(j) ?: continue
                        val k = cut(r.optString("k"), 24)
                        val v = cut(r.optString("v"), 48)
                        if (k.isNotEmpty()) out += Block.Row(k, v, Tone.of(r.optString("tone")))
                    }
                }
                "divider" -> out += Block.Divider
                "note" -> {
                    val t = cut(b.optString("text"), 120)
                    if (t.isNotEmpty()) out += Block.Note(t, Tone.of(b.optString("tone")))
                }
            }
        }
        return out
    }

    /** Collapses newlines and clips to [n] characters so a rogue spec cannot blow up a RemoteViews. */
    internal fun cut(raw: String?, n: Int): String {
        val s = (raw ?: "").replace(Regex("\\s+"), " ").trim()
        return if (s.length <= n) s else s.take(n - 1).trimEnd() + "…"
    }
}
