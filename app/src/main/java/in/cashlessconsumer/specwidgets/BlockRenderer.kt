package `in`.cashlessconsumer.specwidgets

import android.app.PendingIntent
import android.view.View
import android.widget.RemoteViews

/**
 * Turns a [WidgetSpec] into RemoteViews. Blocks are added flat into R.id.body, so a `rows`
 * block of N entries becomes N child views — no nesting, which RemoteViews cannot do.
 */
object BlockRenderer {
    const val PKG = "in.cashlessconsumer.specwidgets"

    fun render(
        spec: WidgetSpec?,
        footer: String,
        refresh: PendingIntent?,
        open: PendingIntent?,
    ): RemoteViews {
        val rv = RemoteViews(PKG, R.layout.widget_zo)
        rv.removeAllViews(R.id.body)
        rv.setTextViewText(R.id.title, spec?.title ?: "Widget")
        val click = open ?: refresh
        if (refresh != null) rv.setOnClickPendingIntent(R.id.refresh_btn, refresh)
        if (click != null) rv.setOnClickPendingIntent(R.id.root, click)

        if (spec == null) {
            rv.addView(R.id.body, big("—", "no widget data yet"))
        } else {
            for (b in spec.blocks) rv.addView(R.id.body, block(b))
            if (spec.blocks.isEmpty()) rv.addView(R.id.body, note("empty spec", Tone.MUTED))
        }

        rv.setTextViewText(R.id.footer, footer)
        rv.setViewVisibility(R.id.footer, if (footer.isBlank()) View.GONE else View.VISIBLE)
        return rv
    }

    private fun block(b: Block): RemoteViews = when (b) {
        is Block.Big -> big(b.value, b.label)
        is Block.Line -> line(b.text, b.tone, b.bold)
        is Block.Progress -> progress(b)
        is Block.Row -> row(b.key, b.value, b.tone)
        Block.Divider -> RemoteViews(PKG, R.layout.widget_divider)
        is Block.Note -> note(b.text, b.tone)
    }

    private fun big(value: String, label: String?): RemoteViews =
        RemoteViews(PKG, R.layout.widget_block_big).apply {
            setTextViewText(R.id.big_value, value)
            setTextViewText(R.id.big_label, label ?: "")
            setViewVisibility(R.id.big_label, if (label == null) View.GONE else View.VISIBLE)
        }

    private fun line(text: String, tone: Tone, bold: Boolean): RemoteViews {
        val layout = if (bold && tone == Tone.DEFAULT) R.layout.widget_block_line_bold else R.layout.widget_block_line
        return RemoteViews(PKG, layout).apply {
            setTextViewText(R.id.line, text)
            setTextColor(R.id.line, if (bold && tone == Tone.DEFAULT) Palette.FG else Palette.text(tone))
        }
    }

    private fun progress(b: Block.Progress): RemoteViews {
        val color = b.tone?.let { Palette.text(it) } ?: Palette.bar(b.pct)
        return RemoteViews(PKG, R.layout.widget_block_progress).apply {
            setTextViewText(R.id.prog_label, b.label)
            setTextViewText(R.id.prog_text, b.text ?: "${b.pct}%")
            setTextColor(R.id.prog_text, color)
            setImageViewBitmap(R.id.prog_bar, Bar.draw(b.pct, color))
        }
    }

    private fun row(key: String, value: String, tone: Tone): RemoteViews =
        RemoteViews(PKG, R.layout.widget_block_row).apply {
            setTextViewText(R.id.row_k, key)
            setTextViewText(R.id.row_v, value)
            setTextColor(R.id.row_v, Palette.text(tone))
        }

    private fun note(text: String, tone: Tone): RemoteViews =
        RemoteViews(PKG, R.layout.widget_block_note).apply {
            setTextViewText(R.id.note, text)
            setTextColor(R.id.note, Palette.text(if (tone == Tone.DEFAULT) Tone.MUTED else tone))
        }
}
