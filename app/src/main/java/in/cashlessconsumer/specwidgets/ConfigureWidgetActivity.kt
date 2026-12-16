package `in`.cashlessconsumer.specwidgets

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.radiobutton.MaterialRadioButton
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import org.json.JSONArray
import org.json.JSONObject
import kotlin.concurrent.thread

/**
 * APPWIDGET_CONFIGURE target: binds one home-screen widget instance to a locally built widget
 * or a server widget. Remote widgets are cached by the provider after binding.
 */
class ConfigureWidgetActivity : AppCompatActivity() {

    private data class Choice(val slug: String, val title: String, val local: Boolean)

    private val choices = mutableListOf<Choice>()
    private val radios = mutableListOf<Pair<Choice, MaterialRadioButton>>()
    private var selected: Choice? = null
    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    private lateinit var choicesContainer: LinearLayout
    private lateinit var emptyText: TextView
    private lateinit var status: TextView
    private lateinit var serverUrl: TextView
    private lateinit var serverDetail: TextView
    private lateinit var inputsHeading: TextView
    private lateinit var inputsContainer: LinearLayout
    private var inputSpecs: List<InputSpec> = emptyList()
    private val inputReaders = mutableListOf<Pair<InputSpec, () -> List<String>>>()
    private var inputsFor: Choice? = null
    private var inputGen = 0

    private val editorLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val savedSlug = result.data?.getStringExtra(EditorActivity.EXTRA_RESULT_SLUG)
            if (!savedSlug.isNullOrBlank()) {
                fill(selectSlug = savedSlug, selectLocal = true)
                status.text = getString(R.string.cfg_saved_select)
            } else {
                fill()
            }
        } else {
            fill(selectSlug = selected?.slug, selectLocal = selected?.local)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        widgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) setResult(RESULT_CANCELED)

        setContentView(R.layout.activity_configure)

        choicesContainer = findViewById(R.id.choices_container)
        emptyText = findViewById(R.id.empty_text)
        status = findViewById(R.id.status)
        serverUrl = findViewById(R.id.server_url)
        serverDetail = findViewById(R.id.server_detail)
        inputsHeading = findViewById(R.id.inputs_heading)
        inputsContainer = findViewById(R.id.inputs_container)

        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }
        findViewById<MaterialButton>(R.id.server_settings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<MaterialButton>(R.id.load_btn).setOnClickListener { loadList() }
        findViewById<MaterialButton>(R.id.new_local).setOnClickListener {
            editorLauncher.launch(Intent(this, EditorActivity::class.java))
        }
        findViewById<MaterialButton>(R.id.edit_local).setOnClickListener { editOrCopySelected() }
        findViewById<MaterialButton>(R.id.save).setOnClickListener { save() }

        fill()
    }

    override fun onResume() {
        super.onResume()
        refreshServerSummary()
    }

    private fun localChoices(): List<Choice> =
        Prefs.localSlugs(this).map { slug ->
            val title = Prefs.localSpec(this, slug)?.let { Drafts.parse(it, slug)?.title }.orEmpty()
            Choice(slug, title, local = true)
        }

    private fun remoteChoices(): List<Choice> {
        val body = Prefs.listCache(this) ?: return emptyList()
        return try {
            WidgetApi.parseList(body)
        } catch (e: Exception) {
            emptyList()
        }.map { Choice(it.slug, it.title, local = false) }
    }

    private fun refreshServerSummary() {
        val base = Prefs.baseUrl(this)
        val cached = remoteChoices().size
        serverUrl.text = base.ifBlank { getString(R.string.main_no_server) }
        serverDetail.text = when {
            base.isBlank() -> getString(R.string.main_server_hint)
            cached == 0 -> getString(R.string.cfg_server_none_cached)
            else -> getString(R.string.cfg_server_cached, cached)
        }
    }

    /** Rebuilds the picker and selects the bound (or default) widget if it is present. */
    private fun fill(selectSlug: String? = null, selectLocal: Boolean? = null) {
        val previous = selected
        choices.clear()
        choices.addAll(localChoices())
        choices.addAll(remoteChoices())

        val wantedSlug = selectSlug ?: previous?.slug ?: Prefs.slug(this, widgetId) ?: Prefs.defaultSlug(this)
        val wantedLocal = selectLocal ?: previous?.local ?: when {
            Prefs.source(this, widgetId) != null -> Prefs.source(this, widgetId) == Prefs.SOURCE_LOCAL
            else -> Prefs.defaultSource(this) == Prefs.SOURCE_LOCAL
        }
        selected = choices.firstOrNull { it.slug == wantedSlug && it.local == wantedLocal }
            ?: choices.firstOrNull { it.slug == wantedSlug }
            ?: choices.firstOrNull()

        refreshServerSummary()
        renderChoices()
        loadInputsFor(selected)
    }

    private fun renderChoices() {
        choicesContainer.removeAllViews()
        radios.clear()
        emptyText.visibility = if (choices.isEmpty()) View.VISIBLE else View.GONE
        val inflater = LayoutInflater.from(this)
        for (choice in choices) {
            val view = inflater.inflate(R.layout.item_choice_card, choicesContainer, false)
            view.findViewById<TextView>(R.id.choice_title).text = choice.title.ifBlank { choice.slug }
            view.findViewById<TextView>(R.id.choice_slug).text =
                if (choice.local) "📱 ${choice.slug}" else "☁ ${choice.slug}"
            val radio = view.findViewById<MaterialRadioButton>(R.id.choice_radio)
            radio.isChecked = choice == selected
            view.setOnClickListener {
                selected = choice
                radios.forEach { (c, r) -> r.isChecked = c == choice }
                loadInputsFor(choice)
            }
            choicesContainer.addView(view)
            radios.add(choice to radio)
        }
    }

    /** Loads the selected widget's input definitions (local spec or remote spec) and renders fields. */
    private fun loadInputsFor(choice: Choice?) {
        val gen = ++inputGen
        if (choice == null) {
            applyInputs(null, emptyList())
            return
        }
        if (choice.local) {
            val raw = Prefs.localSpec(this, choice.slug)
            applyInputs(choice, WidgetSpecParser.tryParse(raw, choice.slug)?.inputs ?: emptyList())
            return
        }
        val base = Prefs.baseUrl(this)
        if (base.isBlank()) {
            applyInputs(choice, emptyList())
            return
        }
        thread(name = "spec-widgets-inputs") {
            val specs: List<InputSpec>? = try {
                val raw = WidgetApi.fetchRaw(base, Prefs.token(this), choice.slug)
                WidgetSpecParser.tryParse(raw, choice.slug)?.inputs ?: emptyList()
            } catch (e: Exception) {
                null
            }
            runOnUiThread {
                if (gen != inputGen || selected != choice) return@runOnUiThread
                if (specs == null) {
                    inputsFor = null
                    inputsHeading.visibility = View.GONE
                    inputsContainer.visibility = View.GONE
                } else {
                    applyInputs(choice, specs)
                }
            }
        }
    }

    private fun applyInputs(choice: Choice?, specs: List<InputSpec>) {
        if (choice != selected) return
        inputsFor = choice
        inputSpecs = specs
        inputReaders.clear()
        inputsContainer.removeAllViews()
        if (specs.isEmpty() || choice == null) {
            inputsHeading.visibility = View.GONE
            inputsContainer.visibility = View.GONE
            return
        }
        inputsHeading.visibility = View.VISIBLE
        inputsContainer.visibility = View.VISIBLE
        val existing = existingInputs()
        for (spec in specs) {
            inputsContainer.addView(buildInputField(spec, existing[spec.key]))
        }
    }

    private fun existingInputs(): Map<String, List<String>> {
        val raw = Prefs.inputs(this, widgetId) ?: return emptyMap()
        return try {
            val o = JSONObject(raw)
            val out = mutableMapOf<String, List<String>>()
            val keys = o.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                out[k] = when (val v = o.opt(k)) {
                    is JSONArray -> (0 until v.length()).mapNotNull { v.optString(it).trim().ifEmpty { null } }
                    is String -> listOf(v.trim()).filter { it.isNotEmpty() }
                    else -> emptyList()
                }
            }
            out
        } catch (e: Exception) {
            emptyMap()
        }
    }

    private fun dp(n: Int): Int = (n * resources.displayMetrics.density).toInt()

    private fun buildInputField(spec: InputSpec, saved: List<String>?): View {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(12) }
        }
        when (spec.type) {
            "choice" -> {
                val til = TextInputLayout(this).apply {
                    hint = spec.hint ?: spec.label
                    boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
                }
                val act = MaterialAutoCompleteTextView(til.context).apply {
                    inputType = InputType.TYPE_NULL
                    setSimpleItems(spec.options.toTypedArray())
                    setText(saved?.firstOrNull() ?: spec.default.orEmpty(), false)
                }
                til.addView(act)
                wrap.addView(til)
                inputReaders += spec to {
                    listOf(act.text.toString().trim()).filter { it.isNotEmpty() }
                }
            }
            "toggle" -> {
                val sw = MaterialSwitch(this).apply {
                    text = spec.label
                    val on = (saved?.firstOrNull() ?: spec.default).let { it.equals("true", true) || it == "1" }
                    isChecked = on
                }
                wrap.addView(sw)
                inputReaders += spec to { listOf(if (sw.isChecked) "true" else "false") }
            }
            else -> {
                val til = TextInputLayout(this).apply {
                    hint = spec.hint ?: spec.label
                    boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
                }
                val et = TextInputEditText(til.context).apply {
                    inputType = if (spec.isList) {
                        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    } else {
                        InputType.TYPE_CLASS_TEXT
                    }
                    if (spec.isList) {
                        minLines = 2
                        gravity = Gravity.TOP or Gravity.START
                    }
                    val initial = saved ?: spec.default?.let { listOf(it) } ?: emptyList()
                    setText(if (spec.isList) initial.joinToString("\n") else initial.firstOrNull().orEmpty())
                }
                til.addView(et)
                wrap.addView(til)
                inputReaders += spec to {
                    if (spec.isList) {
                        et.text.toString().split(Regex("[,\\n]")).map { it.trim() }.filter { it.isNotEmpty() }
                    } else {
                        listOf(et.text.toString().trim()).filter { it.isNotEmpty() }
                    }
                }
            }
        }
        return wrap
    }

    /** Returns null when a required input is blank (status updated). */
    private fun collectInputs(): JSONObject? {
        val obj = JSONObject()
        for ((spec, reader) in inputReaders) {
            val values = reader().map { it.trim() }.filter { it.isNotEmpty() }
            if (spec.required && values.isEmpty()) {
                status.text = getString(R.string.cfg_input_required, spec.label)
                return null
            }
            if (values.isNotEmpty()) obj.put(spec.key, JSONArray(values))
        }
        return obj
    }

    private fun loadList() {
        val base = Prefs.baseUrl(this)
        if (base.isBlank()) {
            status.text = getString(R.string.msg_set_server_first)
            return
        }
        status.text = getString(R.string.cfg_loading)
        thread(name = "spec-widgets-list") {
            try {
                val body = WidgetApi.listRaw(base, Prefs.token(this))
                Prefs.saveList(this, body)
                val count = WidgetApi.parseList(body).size
                runOnUiThread {
                    fill()
                    status.text = getString(R.string.cfg_loaded, count)
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = e.message ?: "request failed" }
            }
        }
    }

    private fun editOrCopySelected() {
        val choice = selected
        if (choice == null) {
            status.text = getString(R.string.cfg_pick_first)
            return
        }
        if (choice.local) {
            editorLauncher.launch(editorIntent(choice.slug))
            return
        }
        val base = Prefs.baseUrl(this)
        if (base.isBlank()) {
            status.text = getString(R.string.msg_set_server_first)
            return
        }
        status.text = getString(R.string.cfg_copying)
        thread(name = "spec-widgets-copy") {
            try {
                val raw = WidgetApi.fetchRaw(base, Prefs.token(this), choice.slug)
                Prefs.saveLocalSpec(this, choice.slug, raw)
                runOnUiThread {
                    status.text = getString(R.string.cfg_copied)
                    editorLauncher.launch(editorIntent(choice.slug))
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = e.message ?: "copy failed" }
            }
        }
    }

    private fun editorIntent(slug: String?): Intent {
        val i = Intent(this, EditorActivity::class.java)
        if (slug != null) i.putExtra(EditorActivity.EXTRA_SLUG, slug)
        return i
    }

    private fun save() {
        val picked = selected
        if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID && picked == null) {
            status.text = getString(R.string.cfg_pick_first)
            return
        }
        if (picked != null) {
            val source = if (picked.local) Prefs.SOURCE_LOCAL else Prefs.SOURCE_REMOTE
            if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                if (inputsFor == picked) {
                    if (inputSpecs.isEmpty()) {
                        Prefs.saveInputs(this, widgetId, "{}")
                    } else {
                        val collected = collectInputs() ?: return
                        Prefs.saveInputs(this, widgetId, collected.toString())
                    }
                    Prefs.clearBody(this, widgetId)
                }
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
}
