package `in`.cashlessconsumer.specwidgets

import org.json.JSONArray
import org.json.JSONObject
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kotlin.math.roundToInt

/** Editable form of one block, kept as plain strings so partial form input never crashes. */
data class DraftBlock(
    var type: String = "line",
    var value: String = "",
    var label: String = "",
    var text: String = "",
    var pct: String = "0",
    var tone: Tone = Tone.DEFAULT,
    var bold: Boolean = false,
    var rowsText: String = "",
)

data class Draft(
    val slug: String,
    val title: String = "",
    val tapUrl: String = "",
    val blocks: MutableList<DraftBlock> = mutableListOf(),
)

/** Converts between on-phone editor drafts and the widget spec JSON format. Pure JVM, unit-tested. */
object Drafts {
    val TYPES = listOf("big", "line", "progress", "rows", "divider", "note")
    val TONES = listOf("default", "muted", "good", "warn", "bad")

    private val SLUG = Regex("^[a-z0-9][a-z0-9-]{0,47}$")
    private val HTTP = Regex("^https?://", RegexOption.IGNORE_CASE)

    fun validSlug(slug: String): Boolean = SLUG.matches(slug)

    fun slugify(raw: String): String {
        val s = raw.lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(48)
            .trimEnd('-')
        return s.ifEmpty { "widget" }
    }

    fun parse(raw: String, fallbackSlug: String = "widget"): Draft? {
        return try {
            val o = JSONObject(raw)
            val slug = o.optString("slug").trim().let { if (validSlug(it)) it else fallbackSlug }
            val blocks = mutableListOf<DraftBlock>()
            val arr = o.optJSONArray("blocks")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    if (blocks.size >= WidgetSpecParser.MAX_BLOCKS) break
                    val b = arr.optJSONObject(i) ?: continue
                    val type = b.optString("type").trim().lowercase()
                    if (type !in TYPES) continue
                    val block = DraftBlock(type = type, tone = Tone.of(b.optString("tone")))
                    when (type) {
                        "big" -> {
                            block.value = b.optString("value")
                            block.label = b.optString("label")
                        }
                        "line" -> {
                            block.text = b.optString("text")
                            block.bold = b.optBoolean("bold", false)
                        }
                        "progress" -> {
                            block.label = b.optString("label")
                            block.pct = Math.round(b.optDouble("value", 0.0)).toInt().toString()
                            block.text = b.optString("text")
                        }
                        "rows" -> {
                            val ra = b.optJSONArray("rows")
                            val lines = mutableListOf<String>()
                            if (ra != null) {
                                for (j in 0 until ra.length()) {
                                    val r = ra.optJSONObject(j) ?: continue
                                    val k = r.optString("k")
                                    val v = r.optString("v")
                                    val tone = r.optString("tone").trim()
                                    val suffix = if (tone.isNotEmpty() && Tone.of(tone) != Tone.DEFAULT) " | $tone" else ""
                                    lines += "$k = $v$suffix"
                                }
                            }
                            block.rowsText = lines.joinToString("\n")
                        }
                        "note" -> block.text = b.optString("text")
                    }
                    blocks += block
                }
            }
            Draft(
                slug = slug,
                title = o.optString("title"),
                tapUrl = o.optString("tap_url"),
                blocks = blocks,
            )
        } catch (e: Exception) {
            null
        }
    }

    /** Builds canonical spec JSON. Throws IllegalArgumentException with a readable message. */
    fun toJson(draft: Draft): String {
        val slug = draft.slug.trim()
        if (!validSlug(slug)) throw IllegalArgumentException("slug must be lowercase letters, digits and hyphens (max 48)")
        val out = JSONArray()
        var drawn = 0
        for (b in draft.blocks) {
            when (b.type) {
                "big" -> {
                    val value = WidgetSpecParser.cut(b.value, 24)
                    if (value.isEmpty()) throw IllegalArgumentException("big block needs a value")
                    val o = JSONObject().put("type", "big").put("value", value)
                    val label = WidgetSpecParser.cut(b.label, 60)
                    if (label.isNotEmpty()) o.put("label", label)
                    out.put(o)
                    drawn++
                }
                "line" -> {
                    val text = WidgetSpecParser.cut(b.text, 180)
                    if (text.isEmpty()) throw IllegalArgumentException("line block needs text")
                    val o = JSONObject().put("type", "line").put("text", text)
                    if (b.tone != Tone.DEFAULT) o.put("tone", b.tone.name.lowercase())
                    if (b.bold) o.put("bold", true)
                    out.put(o)
                    drawn++
                }
                "progress" -> {
                    val pct = b.pct.trim().toFloatOrNull()?.roundToInt()?.coerceIn(0, 100) ?: 0
                    val o = JSONObject()
                        .put("type", "progress")
                        .put("label", WidgetSpecParser.cut(b.label, 40))
                        .put("value", pct)
                    val text = WidgetSpecParser.cut(b.text, 16)
                    if (text.isNotEmpty()) o.put("text", text)
                    if (b.tone != Tone.DEFAULT) o.put("tone", b.tone.name.lowercase())
                    out.put(o)
                    drawn++
                }
                "rows" -> {
                    val rows = JSONArray()
                    for (line in b.rowsText.split('\n')) {
                        if (line.isBlank()) continue
                        val toneSplit = line.split("|", limit = 2)
                        val kv = toneSplit[0].split("=", limit = 2)
                        val k = WidgetSpecParser.cut(kv.getOrNull(0), 24)
                        if (kv.size < 2 || k.isEmpty()) {
                            throw IllegalArgumentException("rows line \"${line.trim().take(30)}\" needs  key = value")
                        }
                        val v = WidgetSpecParser.cut(kv[1], 48)
                        val row = JSONObject().put("k", k).put("v", v)
                        val tone = toneSplit.getOrNull(1)?.let { Tone.of(it) } ?: Tone.DEFAULT
                        if (tone != Tone.DEFAULT) row.put("tone", tone.name.lowercase())
                        rows.put(row)
                    }
                    if (rows.length() == 0) throw IllegalArgumentException("rows block needs at least one  key = value  line")
                    drawn += rows.length()
                    out.put(JSONObject().put("type", "rows").put("rows", rows))
                }
                "divider" -> {
                    out.put(JSONObject().put("type", "divider"))
                    drawn++
                }
                "note" -> {
                    val text = WidgetSpecParser.cut(b.text, 120)
                    if (text.isEmpty()) throw IllegalArgumentException("note block needs text")
                    val o = JSONObject().put("type", "note").put("text", text)
                    if (b.tone != Tone.DEFAULT) o.put("tone", b.tone.name.lowercase())
                    out.put(o)
                    drawn++
                }
                else -> throw IllegalArgumentException("unknown block type \"${b.type}\"")
            }
        }
        if (out.length() == 0) throw IllegalArgumentException("add at least one block")
        if (drawn > WidgetSpecParser.MAX_BLOCKS) {
            throw IllegalArgumentException("too many rows/lines: $drawn drawn, max ${WidgetSpecParser.MAX_BLOCKS}")
        }

        val spec = JSONObject()
            .put("slug", slug)
            .put("version", 1)
            .put("title", WidgetSpecParser.cut(draft.title, 60).ifEmpty { slug })
            .put("blocks", out)
        val tap = draft.tapUrl.trim()
        if (HTTP.containsMatchIn(tap)) spec.put("tap_url", tap)
        spec.put(
            "updated_at",
            OffsetDateTime.now(ZoneOffset.ofHoursMinutes(5, 30)).withNano(0).toString(),
        )
        return spec.toString(2)
    }
}
