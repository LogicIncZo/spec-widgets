package `in`.cashlessconsumer.specwidgets

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.widget.RemoteViews
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Draws a widget instance from either a spec built on this phone or a spec served by a
 * configured remote server. Remote bodies are cached, so a dead network still shows the last good card.
 */
class SpecWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        for (id in ids) refresh(ctx, id)
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        if (intent.action == ACTION_REFRESH) {
            val mgr = AppWidgetManager.getInstance(ctx)
            for (id in mgr.getAppWidgetIds(ComponentName(ctx, SpecWidgetProvider::class.java))) refresh(ctx, id)
        }
    }

    companion object {
        const val ACTION_REFRESH = "in.cashlessconsumer.specwidgets.REFRESH"

        fun refresh(ctx: Context, id: Int) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val source = Prefs.source(ctx, id) ?: Prefs.defaultSource(ctx)
            val slug = Prefs.slug(ctx, id) ?: Prefs.defaultSlug(ctx)

            if (source == Prefs.SOURCE_LOCAL) {
                drawLocal(ctx, mgr, id, slug)
                return
            }

            val base = Prefs.baseUrl(ctx)
            val token = Prefs.token(ctx)
            val cached = Prefs.cachedBody(ctx, id)?.let { WidgetSpecParser.tryParse(it, slug ?: "widget") }

            if (slug == null || base.isBlank()) {
                mgr.updateAppWidget(
                    id,
                    prompt(ctx, id, if (slug == null) "tap to pick or build a widget" else "tap to set a server"),
                )
                return
            }

            mgr.updateAppWidget(id, draw(ctx, id, cached, source = Prefs.SOURCE_REMOTE))

            thread(name = "spec-widget-$id") {
                val spec = try {
                    if (!isOnline(ctx)) return@thread
                    val query = WidgetApi.queryFromInputs(Prefs.inputs(ctx, id))
                    val raw = WidgetApi.fetchRaw(base, token, slug, query)
                    val parsed = WidgetSpecParser.tryParse(raw, slug) ?: throw IllegalStateException("unreadable spec")
                    Prefs.saveBody(ctx, id, raw)
                    parsed
                } catch (e: Exception) {
                    mgr.updateAppWidget(
                        id,
                        draw(ctx, id, cached, source = Prefs.SOURCE_REMOTE, err = e.message ?: "refresh failed"),
                    )
                    return@thread
                }
                mgr.updateAppWidget(id, draw(ctx, id, spec, source = Prefs.SOURCE_REMOTE))
            }
        }

        private fun drawLocal(ctx: Context, mgr: AppWidgetManager, id: Int, slug: String?) {
            val raw = slug?.let { Prefs.localSpec(ctx, it) }
            val spec = raw?.let { WidgetSpecParser.tryParse(it, slug) }
            if (spec == null) {
                mgr.updateAppWidget(id, prompt(ctx, id, "widget not found — tap to edit"))
                return
            }
            mgr.updateAppWidget(id, draw(ctx, id, spec, source = Prefs.SOURCE_LOCAL))
        }

        private fun draw(
            ctx: Context,
            id: Int,
            spec: WidgetSpec?,
            source: String,
            err: String? = null,
        ): RemoteViews =
            BlockRenderer.render(
                spec = spec,
                footer = footer(ctx, id, source, err),
                refresh = pendingRefresh(ctx),
                open = spec?.tapUrl?.let { openUrl(ctx, id, it) },
            )

        private fun footer(ctx: Context, id: Int, source: String, err: String?): String {
            if (source == Prefs.SOURCE_LOCAL) {
                return if (err != null) "on this phone · ${err.take(60)}" else "on this phone"
            }
            val at = Prefs.cachedAt(ctx, id)
            if (at == 0L) return err?.take(80) ?: ""
            val stamp = SimpleDateFormat("d MMM HH:mm", Locale.US).format(Date(at))
            return when {
                err != null -> "$stamp · stale — ${err.take(60)}"
                else -> "updated $stamp"
            }
        }

        private fun prompt(ctx: Context, id: Int, msg: String): RemoteViews {
            val cfg = Intent(ctx, ConfigureWidgetActivity::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            val open = PendingIntent.getActivity(
                ctx, id, cfg, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            return BlockRenderer.render(
                spec = null,
                footer = msg,
                refresh = open,
                open = open,
            )
        }

        private fun openUrl(ctx: Context, id: Int, url: String): PendingIntent =
            PendingIntent.getActivity(
                ctx, 700_000 + id,
                Intent(Intent.ACTION_VIEW, Uri.parse(url)),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        private fun pendingRefresh(ctx: Context): PendingIntent =
            PendingIntent.getBroadcast(
                ctx, 0,
                Intent(ctx, SpecWidgetProvider::class.java).setAction(ACTION_REFRESH),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        private fun isOnline(ctx: Context): Boolean {
            val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return true
            val net = cm.activeNetwork ?: return false
            return cm.getNetworkCapabilities(net)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        }
    }
}
