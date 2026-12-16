package `in`.cashlessconsumer.specwidgets

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import org.json.JSONObject
import kotlin.concurrent.thread

/**
 * On-phone widget builder. Edits a local spec: title, optional tap URL and a flat list of
 * blocks. Saving writes JSON into prefs; no server is involved unless the user taps Upload.
 */
class EditorActivity : Activity() {

    companion object {
        const val EXTRA_SLUG = "slug"
        const val EXTRA_RESULT_SLUG = "result_slug"
    }

    private val drafts = mutableListOf<DraftBlock>()
    private var existingSlug: String? = null

    private lateinit var promptInput: EditText
    private lateinit var slugInput: EditText
    private lateinit var titleInput: EditText
    private lateinit var tapInput: EditText
    private lateinit var blocksContainer: LinearLayout
    private lateinit var previewContainer: FrameLayout
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_editor)

        promptInput = findViewById(R.id.prompt_input)
        slugInput = findViewById(R.id.slug_input)
        titleInput = findViewById(R.id.title_input)
        tapInput = findViewById(R.id.tap_input)
        blocksContainer = findViewById(R.id.blocks_container)
        previewContainer = findViewById(R.id.preview_container)
        status = findViewById(R.id.status)

        existingSlug = intent?.getStringExtra(EXTRA_SLUG)?.takeIf { it.isNotBlank() }
        val saved = existingSlug?.let { Prefs.localSpec(this, it) }
        val draft = saved?.let { Drafts.parse(it, it) } ?: Draft(slug = existingSlug.orEmpty())
        if (draft.blocks.isEmpty() && saved == null) {
            draft.blocks += DraftBlock(type = "big", value = "", label = "")
            draft.blocks += DraftBlock(type = "line", text = "")
        }
        drafts.addAll(draft.blocks)

        slugInput.setText(draft.slug)
        titleInput.setText(draft.title)
        tapInput.setText(draft.tapUrl)
        if (existingSlug != null) {
            slugInput.isEnabled = false
            slugInput.alpha = 0.6f
            findViewById<Button>(R.id.delete_btn).visibility = View.VISIBLE
        }

        findViewById<Button>(R.id.ai_btn).setOnClickListener { buildWithAi() }

        findViewById<Button>(R.id.add_block).setOnClickListener {
            drafts += DraftBlock(type = "line", text = "")
            renderBlocks()
        }
        findViewById<Button>(R.id.preview_btn).setOnClickListener { preview() }
        findViewById<Button>(R.id.save_btn).setOnClickListener { save() }
        findViewById<Button>(R.id.delete_btn).setOnClickListener { confirmDelete() }
        findViewById<Button>(R.id.upload_btn).setOnClickListener { upload() }

        renderBlocks()
    }

    private fun renderBlocks() {
        blocksContainer.removeAllViews()
        drafts.forEachIndexed { i, b -> blocksContainer.addView(buildBlockRow(i, b)) }
    }

    private fun buildBlockRow(index: Int, b: DraftBlock): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF161B22.toInt())
            setPadding(20, 14, 20, 14)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = 14 }
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        val typeSpinner = Spinner(this)
        typeSpinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_item, Drafts.TYPES,
        ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        typeSpinner.setSelection(Drafts.TYPES.indexOf(b.type).coerceAtLeast(0))
        typeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val picked = Drafts.TYPES[position]
                if (picked != b.type) {
                    b.type = picked
                    b.value = ""
                    b.label = ""
                    b.text = ""
                    b.pct = "0"
                    b.bold = false
                    b.rowsText = ""
                    b.tone = Tone.DEFAULT
                    typeSpinner.post { renderBlocks() }
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        header.addView(typeSpinner, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        fun smallBtn(label: String, action: () -> Unit) {
            val btn = Button(this)
            btn.text = label
            btn.setPadding(8, 0, 8, 0)
            btn.setOnClickListener { action() }
            header.addView(btn)
        }
        smallBtn("↑") { if (index > 0) { val t = drafts[index - 1]; drafts[index - 1] = drafts[index]; drafts[index] = t; renderBlocks() } }
        smallBtn("↓") { if (index < drafts.size - 1) { val t = drafts[index + 1]; drafts[index + 1] = drafts[index]; drafts[index] = t; renderBlocks() } }
        smallBtn("✕") { drafts.removeAt(index); renderBlocks() }
        card.addView(header)

        when (b.type) {
            "big" -> {
                card.addView(field("Big value (max 24 chars)", b.value) { b.value = it })
                card.addView(field("Label (optional)", b.label) { b.label = it })
            }
            "line" -> {
                card.addView(field("Text", b.text) { b.text = it })
                card.addView(toneRow(b) { checked -> b.bold = checked })
            }
            "progress" -> {
                card.addView(field("Label", b.label) { b.label = it })
                card.addView(field("Value 0–100", b.pct, InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL) { b.pct = it })
                card.addView(field("Right-hand text (optional)", b.text) { b.text = it })
                card.addView(toneRow(b, null))
            }
            "rows" -> {
                card.addView(field("One row per line:  key = value   (optionally end with  | warn)", b.rowsText, multiline = true) { b.rowsText = it })
            }
            "divider" -> {
                card.addView(TextView(this).apply {
                    text = "— hairline —"
                    setTextColor(0xFF8B949E.toInt())
                    setPadding(0, 10, 0, 0)
                })
            }
            "note" -> {
                card.addView(field("Note text", b.text) { b.text = it })
                card.addView(toneRow(b, null))
            }
        }
        return card
    }

    private fun field(hint: String, value: String, inputType: Int = InputType.TYPE_CLASS_TEXT, multiline: Boolean = false, onChange: (String) -> Unit): EditText =
        EditText(this).apply {
            this.hint = hint
            this.inputType = if (multiline) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE else inputType
            this.minLines = if (multiline) 2 else 1
            setText(value)
            textSize = 13f
            setTextColor(0xFFE6EDF3.toInt())
            setHintTextColor(0xFF6E7681.toInt())
            addTextChangedListener(simpleWatcher { onChange(it) })
        }

    private fun toneRow(b: DraftBlock, bold: ((Boolean) -> Unit)?): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        val toneSpin = Spinner(this)
        toneSpin.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_item, Drafts.TONES,
        ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        toneSpin.setSelection(b.tone.ordinal.coerceIn(0, Drafts.TONES.size - 1))
        toneSpin.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                b.tone = Tone.values()[position.coerceIn(0, Tone.values().size - 1)]
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        row.addView(toneSpin, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (bold != null) {
            val cb = CheckBox(this).apply {
                text = "bold"
                isChecked = b.bold
                setOnCheckedChangeListener { _, checked -> bold(checked) }
            }
            row.addView(cb)
        }
        return row
    }

    private fun simpleWatcher(onChange: (String) -> Unit) = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) = onChange(s?.toString().orEmpty())
    }

    private fun currentDraft(slugOverride: String? = null): Draft = Draft(
        slug = slugOverride ?: slugInput.text.toString().trim(),
        title = titleInput.text.toString().trim(),
        tapUrl = tapInput.text.toString().trim(),
        blocks = drafts,
    )

    private fun resolvedSlug(): String {
        val s = slugInput.text.toString().trim()
        if (s.isNotEmpty()) return s
        val generated = Drafts.slugify(titleInput.text.toString())
        slugInput.setText(generated)
        return generated
    }

    private fun refreshAll() {
        val mgr = AppWidgetManager.getInstance(this)
        val ids = mgr.getAppWidgetIds(ComponentName(this, SpecWidgetProvider::class.java))
        SpecWidgetProvider().onUpdate(this, mgr, ids)
    }

    private fun phoneMetadata(): String {
        val dm = resources.displayMetrics
        val screen = JSONObject()
            .put("width_px", dm.widthPixels)
            .put("height_px", dm.heightPixels)
            .put("width_dp", (dm.widthPixels / dm.density).toInt())
            .put("height_dp", (dm.heightPixels / dm.density).toInt())
            .put("density", dm.density.toDouble())
            .put("density_dpi", dm.densityDpi)
        return JSONObject()
            .put("device", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
            .put("device_model", Build.MODEL)
            .put("device_manufacturer", Build.MANUFACTURER)
            .put("android", Build.VERSION.RELEASE)
            .put("screen", screen)
            .toString()
    }

    private fun buildWithAi() {
        val prompt = promptInput.text.toString().trim()
        if (prompt.isEmpty()) {
            status.text = "describe the widget first"
            return
        }
        val base = Prefs.baseUrl(this)
        if (base.isBlank()) {
            status.text = "set a server URL on the setup screen first"
            return
        }
        val slug = (existingSlug ?: slugInput.text.toString().trim())
            .takeIf { it.isNotEmpty() && Drafts.validSlug(it) } ?: ""
        val body = JSONObject()
            .put("prompt", prompt)
            .put("metadata", JSONObject(phoneMetadata()))
            .apply { if (slug.isNotEmpty()) put("slug", slug) }
            .toString()
        status.text = "asking the agent…"
        val token = Prefs.token(this)
        thread(name = "spec-widget-build") {
            try {
                val raw = WidgetApi.buildRaw(base, token, body)
                val built = WidgetApi.parseBuild(raw)
                    ?: throw IllegalArgumentException("agent response had no spec")
                val draft = Drafts.parse(built.specJson, built.slug.ifEmpty { "widget" })
                    ?: throw IllegalArgumentException("agent spec did not parse")
                val finalSlug = built.slug.ifEmpty { draft.slug }
                val finalDraft = draft.copy(slug = finalSlug)
                runOnUiThread {
                    applyDraft(finalDraft)
                    val by = if (built.model.isBlank()) "agent" else built.model
                    status.text = "built by $by — review, then Save"
                }
            } catch (e: Exception) {
                val msg = "build failed: ${e.message ?: "request failed"}"
                runOnUiThread { status.text = msg }
            }
        }
    }

    private fun applyDraft(draft: Draft) {
        if (existingSlug == null) slugInput.setText(draft.slug)
        titleInput.setText(draft.title)
        tapInput.setText(draft.tapUrl)
        drafts.clear()
        drafts.addAll(draft.blocks)
        renderBlocks()
        preview()
    }

    private fun preview() {
        val draft = currentDraft(slugOverride = resolvedSlug().let { if (Drafts.validSlug(it)) it else "preview" })
        try {
            val json = Drafts.toJson(draft)
            val spec = WidgetSpecParser.tryParse(json, draft.slug) ?: throw IllegalArgumentException("spec did not parse")
            val refresh = PendingIntent.getBroadcast(
                this, 0,
                Intent(this, SpecWidgetProvider::class.java).setAction(SpecWidgetProvider.ACTION_REFRESH),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val rv = BlockRenderer.render(spec, "preview", refresh, null)
            previewContainer.removeAllViews()
            rv.apply(this, previewContainer)
            status.text = "preview updated"
        } catch (e: IllegalArgumentException) {
            status.text = e.message ?: "invalid spec"
        }
    }

    private fun save() {
        val slug = resolvedSlug()
        if (!Drafts.validSlug(slug)) {
            status.text = "slug must be lowercase letters, digits and hyphens (max 48)"
            return
        }
        if (existingSlug == null && Prefs.localSpec(this, slug) != null) {
            status.text = "a local widget with slug '$slug' already exists — pick another"
            return
        }
        val json = try {
            Drafts.toJson(currentDraft(slugOverride = slug))
        } catch (e: IllegalArgumentException) {
            status.text = e.message ?: "invalid spec"
            return
        }
        Prefs.saveLocalSpec(this, slug, json)
        existingSlug = slug
        refreshAll()
        setResult(RESULT_OK, Intent().putExtra(EXTRA_RESULT_SLUG, slug))
        status.text = "saved on this phone"
        finish()
    }

    private fun upload() {
        val base = Prefs.baseUrl(this)
        if (base.isBlank()) {
            status.text = "set a server URL on the setup screen first"
            return
        }
        val slug = resolvedSlug()
        val json = try {
            Drafts.toJson(currentDraft(slugOverride = slug))
        } catch (e: IllegalArgumentException) {
            status.text = e.message ?: "invalid spec"
            return
        }
        status.text = "uploading…"
        thread(name = "spec-widget-upload") {
            val msg = try {
                WidgetApi.putRaw(base, Prefs.token(this), slug, json)
                "uploaded to $base"
            } catch (e: Exception) {
                "upload failed: ${e.message ?: "request failed"}"
            }
            runOnUiThread { status.text = msg }
        }
    }

    private fun confirmDelete() {
        val slug = existingSlug ?: return
        AlertDialog.Builder(this)
            .setTitle("Delete widget?")
            .setMessage("Delete '$slug' from this phone?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                Prefs.deleteLocalSpec(this, slug)
                clearBindings(slug)
                refreshAll()
                setResult(RESULT_OK, Intent().putExtra(EXTRA_RESULT_SLUG, ""))
                finish()
            }
            .show()
    }

    private fun clearBindings(slug: String) {
        val mgr = AppWidgetManager.getInstance(this)
        for (id in mgr.getAppWidgetIds(ComponentName(this, SpecWidgetProvider::class.java))) {
            if (Prefs.slug(this, id) == slug && Prefs.source(this, id) == Prefs.SOURCE_LOCAL) {
                Prefs.clear(this, id)
            }
        }
        if (Prefs.defaultSlug(this) == slug && Prefs.defaultSource(this) == Prefs.SOURCE_LOCAL) {
            Prefs.saveDefaultSlug(this, "")
            Prefs.saveDefaultSource(this, "")
        }
    }
}
