package `in`.cashlessconsumer.specwidgets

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
 * Launcher entry point and APPWIDGET_CONFIGURE target. The picker combines widgets built on
 * this phone with widgets listed by an optional remote server (any host serving /widgets).
 */
class ConfigActivity : Activity() {

    private data class Choice(val slug: String, val title: String, val local: Boolean) {
        override fun toString(): String =
            if (local) "📱 ${title.ifBlank { slug }} ($slug)"
            else "☁ ${title.ifBlank { slug }} ($slug)"
    }

    private val choices = mutableListOf<Choice>()
    private lateinit var spinner: Spinner
    private lateinit var adapter: ArrayAdapter<String>
    private lateinit var status: TextView
    private lateinit var serverInput: EditText
    private lateinit var tokenInput: EditText
    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_config)

        widgetId = intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) setResult(RESULT_CANCELED)

        status = findViewById(R.id.status)
        serverInput = findViewById(R.id.server_input)
        tokenInput = findViewById(R.id.token_input)
        spinner = findViewById(R.id.widget_spin)
        adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, choices.map { it.toString() }).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        spinner.adapter = adapter

        serverInput.setText(Prefs.baseUrl(this))
        tokenInput.setText(Prefs.token(this) ?: "")

        findViewById<Button>(R.id.load).setOnClickListener { loadList() }
        findViewById<Button>(R.id.new_local).setOnClickListener { openEditor(null) }
        findViewById<Button>(R.id.edit_local).setOnClickListener { editOrCopySelected() }
        findViewById<Button>(R.id.save).setOnClickListener { save() }

        fill()
    }

    private fun localChoices(): List<Choice> =
        Prefs.localSlugs(this).map { slug ->
            val title = Prefs.localSpec(this, slug)?.let { Drafts.parse(it, slug)?.title }.orEmpty()
            Choice(slug, title, local = true)
        }

    private fun remoteChoices(): List<Choice> {
        val body = Prefs.listCache(this) ?: return emptyList()
        return try { WidgetApi.parseList(body) } catch (e: Exception) { emptyList() }
            .map { Choice(it.slug, it.title, local = false) }
    }

    /** Rebuilds the picker and selects the bound (or default) widget if it is present. */
    private fun fill(selectSlug: String? = null, selectLocal: Boolean? = null) {
        choices.clear()
        choices.addAll(localChoices())
        choices.addAll(remoteChoices())
        adapter.clear()
        adapter.addAll(choices.map { it.toString() })
        adapter.notifyDataSetChanged()

        val wantedSlug = selectSlug ?: Prefs.slug(this, widgetId) ?: Prefs.defaultSlug(this)
        val wantedLocal = selectLocal ?: when {
            Prefs.source(this, widgetId) != null -> Prefs.source(this, widgetId) == Prefs.SOURCE_LOCAL
            else -> Prefs.defaultSource(this) == Prefs.SOURCE_LOCAL
        }
        val index = choices.indexOfFirst { it.slug == wantedSlug && it.local == wantedLocal }
        if (index >= 0) spinner.setSelection(index)
    }

    private fun loadList() {
        val base = serverInput.text.toString().trim()
        val token = tokenInput.text.toString().trim()
        if (base.isEmpty()) {
            status.text = "Enter a server URL first — or build a widget on this phone with no server."
            return
        }
        status.text = "loading…"
        thread(name = "spec-widgets-list") {
            val result = try {
                val body = WidgetApi.listRaw(base, token)
                Prefs.saveList(this, body)
                "loaded ${WidgetApi.parseList(body).size} server widgets"
            } catch (e: Exception) {
                "${e.message ?: "request failed"}"
            }
            runOnUiThread {
                fill()
                status.text = result
            }
        }
    }

    private fun selectedChoice(): Choice? = choices.getOrNull(spinner.selectedItemPosition)

    private fun editOrCopySelected() {
        val choice = selectedChoice()
        if (choice == null) {
            status.text = "Pick a widget first."
            return
        }
        if (choice.local) {
            openEditor(choice.slug)
            return
        }
        val base = serverInput.text.toString().trim()
        val token = tokenInput.text.toString().trim()
        if (base.isEmpty()) {
            status.text = "Set a server URL to fetch that widget first."
            return
        }
        status.text = "copying to phone…"
        thread(name = "spec-widgets-copy") {
            try {
                val raw = WidgetApi.fetchRaw(base, token, choice.slug)
                Prefs.saveLocalSpec(this, choice.slug, raw)
                runOnUiThread {
                    status.text = "copied — edit and save on this phone"
                    openEditor(choice.slug)
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = e.message ?: "copy failed" }
            }
        }
    }

    private fun openEditor(slug: String?) {
        val i = Intent(this, EditorActivity::class.java)
        if (slug != null) i.putExtra(EditorActivity.EXTRA_SLUG, slug)
        startActivityForResult(i, REQ_EDIT)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_EDIT && resultCode == RESULT_OK) {
            val savedSlug = data?.getStringExtra(EditorActivity.EXTRA_RESULT_SLUG)
            fill(selectSlug = savedSlug, selectLocal = true)
            status.text = if (savedSlug != null) "saved on phone — tap Save & refresh to bind it" else "updated"
        }
    }

    private fun save() {
        Prefs.saveBaseUrl(this, serverInput.text.toString())
        Prefs.saveToken(this, tokenInput.text.toString())
        val picked = selectedChoice()
        if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID && picked == null) {
            status.text = "Pick a widget first — or build one with “New widget on phone”."
            return
        }
        if (picked != null) {
            val source = if (picked.local) Prefs.SOURCE_LOCAL else Prefs.SOURCE_REMOTE
            if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                Prefs.saveSlug(this, widgetId, picked.slug)
                Prefs.saveSource(this, widgetId, source)
            }
            Prefs.saveDefaultSlug(this, picked.slug)
            Prefs.saveDefaultSource(this, source)
        }

        val mgr = AppWidgetManager.getInstance(this)
        val ids = mgr.getAppWidgetIds(ComponentName(this, SpecWidgetProvider::class.java))
        SpecWidgetProvider().onUpdate(this, mgr, ids)
        if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        }
        finish()
    }

    companion object {
        private const val REQ_EDIT = 101
    }
}
