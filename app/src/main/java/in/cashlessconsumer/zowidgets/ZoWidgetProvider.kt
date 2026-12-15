package `in`.cashlessconsumer.zowidgets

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
 * Fetches the spec Zo serves for this instance's slug, caches the body, and draws it.
 * The cached body is drawn first, so a slow or dead network still shows the last good widget.
 */
class ZoWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        for (id in ids) refresh(ctx, id)
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        if (intent.action == ACTION_REFRESH) {
            val mgr = AppWidgetManager.getInstance(ctx)
            for (id in mgr.getAppWidgetIds(ComponentName(ctx, ZoWidgetProvider::class.java))) refresh(ctx, id)
        }
    }

    companion object {
        const val ACTION_REFRESH = "in.cashlessconsumer.zowidgets.REFRESH"

        fun refresh(ctx: Context, id: Int) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val slug = Prefs.slug(ctx, id) ?: Prefs.defaultSlug(ctx)
            val token = Prefs.token(ctx)
            val cached = Prefs.cachedBody(ctx, id)?.let { WidgetSpecParser.tryParse(it, slug ?: "widget") }

            if (slug == null || token == null) {
                mgr.updateAppWidget(id, prompt(ctx, id, if (slug == null) "tap to pick a widget" else "tap to set token"))
                return
            }

            mgr.updateAppWidget(id, draw(ctx, id, cached, slug))

            thread(name = "zo-widget-$id") {
                val spec = try {
                    if (!isOnline(ctx)) return@thread
                    val raw = WidgetApi.fetchRaw(Prefs.baseUrl(ctx), token, slug)
                    val parsed = WidgetSpecParser.tryParse(raw, slug) ?: throw IllegalStateException("unreadable spec")
                    Prefs.saveBody(ctx, id, raw)
                    parsed
                } catch (e: Exception) {
                    mgr.updateAppWidget(id, draw(ctx, id, cached, slug, err = e.message ?: "refresh failed"))
                    return@thread
                }
                mgr.updateAppWidget(id, draw(ctx, id, spec, slug))
            }
        }

        private fun draw(ctx: Context, id: Int, spec: WidgetSpec?, slug: String, err: String? = null): RemoteViews =
            BlockRenderer.render(
                spec = spec,
                footer = footer(ctx, id, err),
                refresh = pendingRefresh(ctx),
                open = spec?.tapUrl?.let { openUrl(ctx, id, it) },
            )

        private fun footer(ctx: Context, id: Int, err: String?): String {
            val at = Prefs.cachedAt(ctx, id)
            if (at == 0L) return err?.take(80) ?: ""
            val stamp = SimpleDateFormat("d MMM HH:mm", Locale.US).format(Date(at))
            return when {
                err != null -> "$stamp · stale — ${err.take(60)}"
                else -> "updated $stamp"
            }
        }

        private fun prompt(ctx: Context, id: Int, msg: String): RemoteViews {
            val cfg = Intent(ctx, ConfigActivity::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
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
                Intent(ctx, ZoWidgetProvider::class.java).setAction(ACTION_REFRESH),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        private fun isOnline(ctx: Context): Boolean {
            val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return true
            val net = cm.activeNetwork ?: return false
            return cm.getNetworkCapabilities(net)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        }
    }
}
