package `in`.cashlessconsumer.specwidgets

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * App settings, remote list cache and locally built widgets.
 *
 * Local specs live under `local_spec_<slug>` in plain prefs — they are the user's own
 * phone-side widgets and work with no server configured at all.
 */
object Prefs {
    private const val SECURE = "spec_widgets_secrets"
    private const val PLAIN = "spec_widgets_prefs"
    private const val LOCAL_PREFIX = "local_spec_"

    const val SOURCE_LOCAL = "local"
    const val SOURCE_REMOTE = "remote"

    private fun secure(ctx: Context) = EncryptedSharedPreferences.create(
        ctx, SECURE,
        MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    private fun plain(ctx: Context) = ctx.getSharedPreferences(PLAIN, Context.MODE_PRIVATE)

    /** Optional bearer token for the remote server. Blank means no auth header is sent. */
    fun token(ctx: Context): String? =
        secure(ctx).getString("token", null)?.takeIf { it.isNotBlank() }

    fun saveToken(ctx: Context, token: String) {
        secure(ctx).edit().putString("token", token.trim()).apply()
    }

    /** Base URL of the widget server, with any path prefix, e.g. https://box.opentunnel.xyz */
    fun baseUrl(ctx: Context): String = plain(ctx).getString("base_url", "").orEmpty()

    fun saveBaseUrl(ctx: Context, base: String) {
        plain(ctx).edit().putString("base_url", base.trim().trimEnd('/')).apply()
    }

    /** Which spec a widget instance renders. Each widget id gets its own source + slug. */
    fun source(ctx: Context, widgetId: Int): String? =
        plain(ctx).getString("source_$widgetId", null)?.takeIf { it.isNotBlank() }

    fun saveSource(ctx: Context, widgetId: Int, source: String) {
        plain(ctx).edit().putString("source_$widgetId", source.trim()).apply()
    }

    fun slug(ctx: Context, widgetId: Int): String? =
        plain(ctx).getString("slug_$widgetId", null)?.takeIf { it.isNotBlank() }

    fun saveSlug(ctx: Context, widgetId: Int, slug: String) {
        plain(ctx).edit().putString("slug_$widgetId", slug.trim()).apply()
    }

    /** Fallback used by widget instances that were never configured, and pre-selected in the picker. */
    fun defaultSlug(ctx: Context): String? =
        plain(ctx).getString("slug_default", null)?.takeIf { it.isNotBlank() }

    fun saveDefaultSlug(ctx: Context, slug: String) {
        plain(ctx).edit().putString("slug_default", slug.trim()).apply()
    }

    fun defaultSource(ctx: Context): String? =
        plain(ctx).getString("source_default", null)?.takeIf { it.isNotBlank() }

    fun saveDefaultSource(ctx: Context, source: String) {
        plain(ctx).edit().putString("source_default", source.trim()).apply()
    }

    // ---- locally built widgets (phone-side specs) ----

    fun localSlugs(ctx: Context): List<String> =
        plain(ctx).all.keys
            .filter { it.startsWith(LOCAL_PREFIX) }
            .map { it.removePrefix(LOCAL_PREFIX) }
            .filter { it.isNotBlank() }
            .sorted()

    fun localSpec(ctx: Context, slug: String): String? =
        plain(ctx).getString(LOCAL_PREFIX + slug, null)

    fun saveLocalSpec(ctx: Context, slug: String, json: String) {
        plain(ctx).edit().putString(LOCAL_PREFIX + slug, json).apply()
    }

    fun deleteLocalSpec(ctx: Context, slug: String) {
        plain(ctx).edit().remove(LOCAL_PREFIX + slug).apply()
    }

    // ---- remote widget cache ----

    /** Last good spec body for a remote widget, kept verbatim so a failed refresh still draws. */
    fun cachedBody(ctx: Context, widgetId: Int): String? =
        plain(ctx).getString("body_$widgetId", null)

    fun cachedAt(ctx: Context, widgetId: Int): Long = plain(ctx).getLong("at_$widgetId", 0L)

    fun saveBody(ctx: Context, widgetId: Int, body: String, at: Long = System.currentTimeMillis()) {
        plain(ctx).edit().putString("body_$widgetId", body).putLong("at_$widgetId", at).apply()
    }

    fun clearBody(ctx: Context, widgetId: Int) {
        plain(ctx).edit().remove("body_$widgetId").remove("at_$widgetId").apply()
    }

    /** Per-widget input values: a JSON object mapping each input key to a JSON array of strings. */
    fun inputs(ctx: Context, widgetId: Int): String? =
        plain(ctx).getString("inputs_$widgetId", null)?.takeIf { it.isNotBlank() }

    fun saveInputs(ctx: Context, widgetId: Int, json: String) {
        plain(ctx).edit().putString("inputs_$widgetId", json).apply()
    }

    fun clear(ctx: Context, widgetId: Int) {
        plain(ctx).edit()
            .remove("source_$widgetId")
            .remove("slug_$widgetId")
            .remove("body_$widgetId")
            .remove("at_$widgetId")
            .remove("inputs_$widgetId")
            .apply()
    }

    /** Last remote widget list, so the config screen is populated before the network answers. */
    fun listCache(ctx: Context): String? = plain(ctx).getString("list_json", null)

    fun listSyncedAt(ctx: Context): Long = plain(ctx).getLong("list_synced_at", 0L)

    fun clearListCache(ctx: Context) {
        plain(ctx).edit().remove("list_json").remove("list_synced_at").apply()
    }

    fun saveList(ctx: Context, json: String) {
        plain(ctx).edit()
            .putString("list_json", json)
            .putLong("list_synced_at", System.currentTimeMillis())
            .apply()
    }

    /** Last automatic update check timestamp (epoch ms). */
    fun lastUpdateCheck(ctx: Context): Long = plain(ctx).getLong("last_update_check", 0L)

    fun saveLastUpdateCheck(ctx: Context, at: Long) =
        plain(ctx).edit().putLong("last_update_check", at).apply()
}
