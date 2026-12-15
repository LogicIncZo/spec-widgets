package `in`.cashlessconsumer.zowidgets

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

object Prefs {
    private const val SECURE = "zo_widgets_secrets"
    private const val PLAIN = "zo_widgets_prefs"
    const val DEFAULT_BASE = "https://cashlessconsumer.zo.space"

    private fun secure(ctx: Context) = EncryptedSharedPreferences.create(
        ctx, SECURE,
        MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    private fun plain(ctx: Context) = ctx.getSharedPreferences(PLAIN, Context.MODE_PRIVATE)

    fun token(ctx: Context): String? =
        secure(ctx).getString("token", null)?.takeIf { it.isNotBlank() }

    fun saveToken(ctx: Context, token: String) {
        secure(ctx).edit().putString("token", token.trim()).apply()
    }

    fun baseUrl(ctx: Context): String =
        plain(ctx).getString("base_url", null)?.takeIf { it.isNotBlank() } ?: DEFAULT_BASE

    fun saveBaseUrl(ctx: Context, base: String) {
        val clean = base.trim().trimEnd('/').ifEmpty { DEFAULT_BASE }
        plain(ctx).edit().putString("base_url", clean).apply()
    }

    /** Which spec a widget instance renders. Each widget id gets its own slug. */
    fun slug(ctx: Context, widgetId: Int): String? =
        plain(ctx).getString("slug_$widgetId", null)?.takeIf { it.isNotBlank() }

    fun saveSlug(ctx: Context, widgetId: Int, slug: String) {
        plain(ctx).edit().putString("slug_$widgetId", slug.trim()).apply()
    }
    /** Slug used by widget instances that were never configured, and pre-selected in the picker. */
    fun defaultSlug(ctx: Context): String? =
        plain(ctx).getString("slug_default", null)?.takeIf { it.isNotBlank() }

    fun saveDefaultSlug(ctx: Context, slug: String) {
        plain(ctx).edit().putString("slug_default", slug.trim()).apply()
    }

    /** Last good spec body, kept verbatim so a failed refresh still draws something real. */
    fun cachedBody(ctx: Context, widgetId: Int): String? =
        plain(ctx).getString("body_$widgetId", null)

    fun cachedAt(ctx: Context, widgetId: Int): Long = plain(ctx).getLong("at_$widgetId", 0L)

    fun saveBody(ctx: Context, widgetId: Int, body: String, at: Long = System.currentTimeMillis()) {
        plain(ctx).edit().putString("body_$widgetId", body).putLong("at_$widgetId", at).apply()
    }

    fun clear(ctx: Context, widgetId: Int) {
        plain(ctx).edit().remove("slug_$widgetId").remove("body_$widgetId").remove("at_$widgetId").apply()
    }

    /** Last widget list, so the config screen is populated before the network answers. */
    fun listCache(ctx: Context): String? = plain(ctx).getString("list_json", null)

    fun saveList(ctx: Context, json: String) = plain(ctx).edit().putString("list_json", json).apply()
}
