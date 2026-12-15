package `in`.cashlessconsumer.zowidgets

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import kotlin.concurrent.thread

/**
 * Doubles as the launcher entry point and the APPWIDGET_CONFIGURE target: pick which spec
 * this widget instance renders, and set the server + token once for the whole app.
 */
class ConfigActivity : Activity() {

    private val slugs = mutableListOf<String>()
    private lateinit var spinner: Spinner
    private lateinit var adapter: ArrayAdapter<String>
    private lateinit var status: TextView
    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_config)

        widgetId = intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) setResult(RESULT_CANCELED)

        status = findViewById(R.id.status)
        spinner = findViewById(R.id.widget_spin)
        adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, slugs).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        spinner.adapter = adapter

        findViewById<EditText>(R.id.server_input).setText(Prefs.baseUrl(this))
        findViewById<EditText>(R.id.token_input).setText(Prefs.token(this) ?: "")

        Prefs.listCache(this)?.let { fill(WidgetApi.parseList(it)) }
        findViewById<Button>(R.id.load).setOnClickListener { loadList() }
        findViewById<Button>(R.id.save).setOnClickListener { save() }
    }

    private fun loadList() {
        val base = findViewById<EditText>(R.id.server_input).text.toString().trim()
        val token = findViewById<EditText>(R.id.token_input).text.toString().trim()
        if (token.isEmpty()) {
            status.text = getString(R.string.cfg_need_token)
            return
        }
        status.text = "loading…"
        thread(name = "zo-widgets-list") {
            val result = try {
                val body = WidgetApi.listRaw(base, token)
                Prefs.saveList(this, body)
                "loaded ${WidgetApi.parseList(body).size} widgets"
            } catch (e: Exception) {
                "${e.message ?: "request failed"}"
            }
            runOnUiThread {
                fill(WidgetApi.parseList(Prefs.listCache(this) ?: "{}"))
                status.text = result
            }
        }
    }

    private fun fill(entries: List<WidgetApi.Entry>) {
        slugs.clear()
        slugs.addAll(entries.map { it.toString() })
        adapter.notifyDataSetChanged()
        val wanted = Prefs.slug(this, widgetId) ?: Prefs.defaultSlug(this)
        val index = entries.indexOfFirst { it.slug == wanted }
        if (index >= 0) spinner.setSelection(index)
    }

    private fun save() {
        Prefs.saveBaseUrl(this, findViewById<EditText>(R.id.server_input).text.toString())
        Prefs.saveToken(this, findViewById<EditText>(R.id.token_input).text.toString())
        val picked = slugs.getOrNull(spinner.selectedItemPosition)?.substringBefore(" — ")?.trim()
        if (picked.isNullOrEmpty()) {
            status.text = "pick a widget first (tap “Load widget list”)"
            return
        }
        if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) Prefs.saveSlug(this, widgetId, picked)
        Prefs.saveDefaultSlug(this, picked)

        val mgr = AppWidgetManager.getInstance(this)
        val ids = mgr.getAppWidgetIds(ComponentName(this, ZoWidgetProvider::class.java))
        ZoWidgetProvider().onUpdate(this, mgr, ids)
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        finish()
    }

}
