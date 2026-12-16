package `in`.cashlessconsumer.specwidgets

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.radiobutton.MaterialRadioButton
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import org.json.JSONArray
import org.json.JSONObject
import kotlin.concurrent.thread

/**
 * APPWIDGET_CONFIGURE target: binds one home-screen widget instance to a locally built widget
 * or a server widget. Shows a live preview, the widget choice, and the chosen widget's inputs.
 */
class ConfigureWidgetActivity : AppCompatActivity() {

    private data class Choice(val slug: String, val title: String, val local: Boolean)

    private val choices = mutableListOf<Choice>()
    private val radios = mutableListOf<Pair<Choice, MaterialRadioButton>>()
    private val cards = mutableListOf<Pair<Choice, MaterialCardView>>()
    private val remoteSpecCache = mutableMapOf<String, WidgetSpec>()
    private var selected: Choice? = null
    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    private lateinit var choicesContainer: LinearLayout
    private lateinit var emptyText: TextView
    private lateinit var serverUrl: TextView
    private lateinit var serverDetail: TextView
    private lateinit var serverIcon: View
    private lateinit var inputsHeading: TextView
    private lateinit var inputsHint: TextView
    private lateinit var inputsContainer: LinearLayout
    private lateinit var previewContainer: FrameLayout
    private lateinit var scroll: ScrollView
    private lateinit var loadBtn: MaterialButton
    private lateinit var editBtn: MaterialButton
    private lateinit var saveBtn: MaterialButton
    private lateinit var toolbar: MaterialToolbar
    private var loading = false

    private var inputSpecs: List<InputSpec> = emptyList()
    private val inputReaders = mutableListOf<Pair<InputSpec, () -> List<String>>>()
    private val inputTils = mutableMapOf<String, TextInputLayout>()
    private var inputsFor: Choice? = null
    private var inputGen = 0

    private val editorLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val savedSlug = result.data?.getStringExtra(EditorActivity.EXTRA_RESULT_SLUG)
            if (!savedSlug.isNullOrBlank()) {
                fill(selectSlug = savedSlug, selectLocal = true)
                snack(getString(R.string.cfg_saved_select))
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
        serverUrl = findViewById(R.id.server_url)
        serverDetail = findViewById(R.id.server_detail)
        serverIcon = findViewById(R.id.server_icon)
        inputsHeading = findViewById(R.id.inputs_heading)
        inputsHint = findViewById(R.id.inputs_hint)
        inputsContainer = findViewById(R.id.inputs_container)
        previewContainer = findViewById(R.id.preview_container)
        scroll = findViewById(R.id.scroll)
        loadBtn = findViewById(R.id.load_btn)
        editBtn = findViewById(R.id.edit_local)
        saveBtn = findViewById(R.id.save)

        toolbar = findViewById(R.id.toolbar)
        toolbar.inflateMenu(R.menu.menu_configure)
        toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_refresh -> {
                    loadList()
                    true
                }
                else -> false
            }
        }

        toolbar.setNavigationOnClickListener { finish() }
        findViewById<MaterialButton>(R.id.server_settings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        loadBtn.setOnClickListener { loadList() }
        findViewById<MaterialButton>(R.id.new_local).setOnClickListener {
            editorLauncher.launch(Intent(this, EditorActivity::class.java))
        }
        editBtn.setOnClickListener { editOrCopySelected() }
        saveBtn.setOnClickListener { save() }

        fill()
    }

    override fun onResume() {
        super.onResume()
        refreshServerSummary()
    }

    private fun snack(message: String, action: String? = null, onAction: (() -> Unit)? = null) {
        val bar = Snackbar.make(findViewById(android.R.id.content), message, Snackbar.LENGTH_LONG)
        if (action != null && onAction != null) bar.setAction(action) { onAction() }
        bar.show()
    }

    private fun dp(n: Int): Int = (n * resources.displayMetrics.density).toInt()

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
        serverIcon.alpha = if (base.isBlank()) 0.5f else 1f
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
        cards.clear()
        emptyText.visibility = if (choices.isEmpty()) View.VISIBLE else View.GONE
        val inflater = LayoutInflater.from(this)
        val locals = choices.filter { it.local }
        val remotes = choices.filter { !it.local }
        if (locals.isNotEmpty()) {
            choicesContainer.addView(groupHeader(getString(R.string.cfg_local_group)))
            locals.forEach { choicesContainer.addView(choiceCard(inflater, it)) }
        }
        if (remotes.isNotEmpty()) {
            choicesContainer.addView(groupHeader(getString(R.string.cfg_remote_group)))
            remotes.forEach { choicesContainer.addView(choiceCard(inflater, it)) }
        }
        updateSelectionControls()
    }

    private fun groupHeader(text: String): TextView =
        TextView(this).apply {
            this.text = text.uppercase()
            textSize = 12f
            letterSpacing = 0.08f
            setTextColor(getColor(R.color.md_on_surface_variant))
            setPadding(0, dp(16), 0, dp(4))
        }

    private fun choiceCard(inflater: LayoutInflater, choice: Choice): View {
        val view = inflater.inflate(R.layout.item_choice_card, choicesContainer, false) as MaterialCardView
        val titleText = choice.title.ifBlank { choice.slug }
        view.findViewById<TextView>(R.id.choice_title).text = titleText
        val badge = view.findViewById<TextView>(R.id.choice_badge)
        badge.text = getString(if (choice.local) R.string.badge_phone else R.string.badge_server)
        val slugView = view.findViewById<TextView>(R.id.choice_slug)
        slugView.text = choice.slug
        slugView.visibility = if (titleText == choice.slug) View.GONE else View.VISIBLE
        val radio = view.findViewById<MaterialRadioButton>(R.id.choice_radio)
        val isSelected = choice == selected
        radio.isChecked = isSelected
        view.isCheckable = true
        view.isChecked = isSelected
        view.setOnClickListener { select(choice) }
        radios.add(choice to radio)
        cards.add(choice to view)
        return view
    }

    private fun select(choice: Choice) {
        if (selected == choice) return
        selected = choice
        radios.forEach { (c, r) -> r.isChecked = c == choice }
        cards.forEach { (c, card) -> card.isChecked = c == choice }
        updateSelectionControls()
        loadInputsFor(choice)
    }

    private fun updateSelectionControls() {
        editBtn.isEnabled = selected != null
        saveBtn.isEnabled = selected != null
    }

    private fun placeholder(textRes: Int): TextView =
        TextView(this).apply {
            text = getString(textRes)
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(getColor(R.color.md_on_surface_variant))
            setPadding(dp(12), dp(20), dp(12), dp(20))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
            )
        }

    private fun renderPreview(spec: WidgetSpec?) {
        previewContainer.removeAllViews()
        if (spec == null) {
            previewContainer.addView(placeholder(R.string.cfg_preview_none))
            return
        }
        try {
            val rv = BlockRenderer.render(spec, "", null, null)
            rv.apply(this, previewContainer)
        } catch (e: Exception) {
            previewContainer.removeAllViews()
            previewContainer.addView(placeholder(R.string.cfg_preview_none))
        }
    }

    /** Loads the selected widget's preview and input definitions (local spec or remote spec). */
    private fun loadInputsFor(choice: Choice?) {
        val gen = ++inputGen
        if (choice == null) {
            renderPreview(null)
            applyInputs(null, emptyList())
            return
        }
        if (choice.local) {
            val spec = Prefs.localSpec(this, choice.slug)?.let { WidgetSpecParser.tryParse(it, choice.slug) }
            renderPreview(spec)
            applyInputs(choice, spec?.inputs ?: emptyList())
            return
        }
        val base = Prefs.baseUrl(this)
        if (base.isBlank()) {
            renderPreview(null)
            applyInputs(choice, emptyList())
            return
        }
        remoteSpecCache[choice.slug]?.let { cached ->
            renderPreview(cached)
            applyInputs(choice, cached.inputs)
            return
        }
        previewContainer.removeAllViews()
        previewContainer.addView(placeholder(R.string.cfg_preview_loading))
        applyInputs(choice, emptyList())
        thread(name = "spec-widget-inputs") {
            val spec: WidgetSpec? = try {
                val raw = WidgetApi.fetchRaw(base, Prefs.token(this), choice.slug)
                WidgetSpecParser.tryParse(raw, choice.slug)
            } catch (e: Exception) {
                null
            }
            runOnUiThread {
                if (gen != inputGen || selected != choice) return@runOnUiThread
                if (spec == null) {
                    renderPreview(null)
                    snack(getString(R.string.cfg_preview_failed))
                    applyInputs(choice, emptyList())
                } else {
                    remoteSpecCache[choice.slug] = spec
                    renderPreview(spec)
                    applyInputs(choice, spec.inputs)
                }
            }
        }
    }

    private fun applyInputs(choice: Choice?, specs: List<InputSpec>) {
        if (choice != selected) return
        inputsFor = choice
        inputSpecs = specs
        inputReaders.clear()
        inputTils.clear()
        inputsContainer.removeAllViews()
        if (specs.isEmpty() || choice == null) {
            inputsHeading.visibility = View.GONE
            inputsHint.visibility = View.GONE
            inputsContainer.visibility = View.GONE
            return
        }
        inputsHeading.visibility = View.VISIBLE
        inputsHint.visibility = View.VISIBLE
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

    private fun simpleWatcher(after: (String) -> Unit) = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) = after(s?.toString().orEmpty())
    }

    private fun labeledField(spec: InputSpec, view: EditText): TextInputLayout =
        TextInputLayout(this).apply {
            hint = spec.label
            spec.hint?.takeIf { it.isNotBlank() }?.let { helperText = it }
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            inputTils[spec.key] = this
        }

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
                val act = MaterialAutoCompleteTextView(this).apply {
                    inputType = InputType.TYPE_NULL
                    setSimpleItems(spec.options.toTypedArray())
                    setText(saved?.firstOrNull() ?: spec.default.orEmpty(), false)
                }
                val til = labeledField(spec, act)
                act.addTextChangedListener(simpleWatcher { til.error = null })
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
                val et = TextInputEditText(this).apply {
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
                val til = labeledField(spec, et)
                et.addTextChangedListener(simpleWatcher { til.error = null })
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

    /** Returns null when a required input is blank (fields highlighted, snackbar shown). */
    private fun collectInputs(): JSONObject? {
        val obj = JSONObject()
        var firstMissing: TextInputLayout? = null
        for ((spec, reader) in inputReaders) {
            val values = reader().map { it.trim() }.filter { it.isNotEmpty() }
            val til = inputTils[spec.key]
            if (spec.required && values.isEmpty()) {
                til?.error = getString(R.string.cfg_input_required_field)
                if (firstMissing == null) firstMissing = til
            } else {
                til?.error = null
                if (values.isNotEmpty()) obj.put(spec.key, JSONArray(values))
            }
        }
        val missing = firstMissing ?: return obj
        snack(getString(R.string.cfg_inputs_fix))
        missing.editText?.requestFocus()
        scroll.post {
            missing.requestRectangleOnScreen(Rect(0, 0, missing.width, missing.height), true)
        }
        return null
    }

    private fun setLoading(on: Boolean) {
        loading = on
        loadBtn.isEnabled = !on
        loadBtn.text = getString(if (on) R.string.cfg_loading else R.string.cfg_load)
        toolbar.menu.findItem(R.id.action_refresh)?.isEnabled = !on
    }

    private fun loadList() {
        if (loading) return
        val base = Prefs.baseUrl(this)
        if (base.isBlank()) {
            snack(getString(R.string.msg_set_server_first), getString(R.string.menu_settings)) {
                startActivity(Intent(this, SettingsActivity::class.java))
            }
            return
        }
        setLoading(true)
        thread(name = "spec-widgets-list") {
            try {
                val body = WidgetApi.listRaw(base, Prefs.token(this))
                Prefs.saveList(this, body)
                val count = WidgetApi.parseList(body).size
                runOnUiThread {
                    setLoading(false)
                    remoteSpecCache.clear()
                    fill()
                    snack(getString(R.string.cfg_loaded, count))
                }
            } catch (e: Exception) {
                runOnUiThread {
                    setLoading(false)
                    snack(
                        getString(R.string.cfg_load_failed, e.message ?: "request failed"),
                        getString(R.string.action_retry),
                    ) { loadList() }
                }
            }
        }
    }

    private fun editOrCopySelected() {
        val choice = selected
        if (choice == null) {
            snack(getString(R.string.cfg_pick_first))
            return
        }
        if (choice.local) {
            editorLauncher.launch(editorIntent(choice.slug))
            return
        }
        val base = Prefs.baseUrl(this)
        if (base.isBlank()) {
            snack(getString(R.string.msg_set_server_first), getString(R.string.menu_settings)) {
                startActivity(Intent(this, SettingsActivity::class.java))
            }
            return
        }
        editBtn.isEnabled = false
        snack(getString(R.string.cfg_copying))
        thread(name = "spec-widgets-copy") {
            try {
                val raw = WidgetApi.fetchRaw(base, Prefs.token(this), choice.slug)
                Prefs.saveLocalSpec(this, choice.slug, raw)
                runOnUiThread {
                    editBtn.isEnabled = true
                    editorLauncher.launch(editorIntent(choice.slug))
                }
            } catch (e: Exception) {
                runOnUiThread {
                    editBtn.isEnabled = true
                    snack(
                        getString(R.string.cfg_copy_failed, e.message ?: "request failed"),
                        getString(R.string.action_retry),
                    ) { editOrCopySelected() }
                }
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
            snack(getString(R.string.cfg_pick_first))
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
