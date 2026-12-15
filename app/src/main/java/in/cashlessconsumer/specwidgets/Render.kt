package `in`.cashlessconsumer.specwidgets

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF

object Palette {
    const val FG = 0xFFE6EDF3.toInt()
    const val BODY = 0xFFC9D1D9.toInt()
    const val MUTED = 0xFF8B949E.toInt()
    const val DIM = 0xFF6E7681.toInt()
    const val GOOD = 0xFF3FB950.toInt()
    const val WARN = 0xFFD29922.toInt()
    const val BAD = 0xFFF85149.toInt()
    const val TRACK_COLOR = 0xFF21262D.toInt()

    fun text(tone: Tone): Int = when (tone) {
        Tone.GOOD -> GOOD
        Tone.WARN -> WARN
        Tone.BAD -> BAD
        Tone.MUTED -> MUTED
        Tone.DEFAULT -> BODY
    }

    /** Bar colour: low fill reads fine, high fill reads dangerous. Overridden by an explicit tone. */
    fun bar(pct: Int): Int = when {
        pct >= 80 -> BAD
        pct >= 50 -> WARN
        else -> GOOD
    }
}

/** Rounded bar drawn as a bitmap — RemoteViews cannot style a progress drawable for us. */
object Bar {
    fun draw(pct: Int, color: Int, widthPx: Int = 512, heightPx: Int = 40): Bitmap {
        val bmp = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val radius = heightPx / 2f

        canvas.drawRoundRect(
            RectF(0f, 0f, widthPx.toFloat(), heightPx.toFloat()), radius, radius,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Palette.TRACK_COLOR },
        )

        val filled = pct.coerceIn(0, 100)
        if (filled > 0) {
            val w = (widthPx * filled / 100f).coerceAtLeast(heightPx.toFloat())
            canvas.drawRoundRect(
                RectF(0f, 0f, w, heightPx.toFloat()), radius, radius,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color },
            )
        }
        return bmp
    }
}
