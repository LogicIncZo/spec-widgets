package `in`.cashlessconsumer.specwidgets

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import org.json.JSONObject
import kotlin.concurrent.thread

/**
 * On-phone widget builder. Edits a local spec: title, optional tap URL and a flat list of
 * blocks. Saving writes JSON into prefs; no server is involved unless the user taps Upload.
 */
class EditorActivity : AppCompatActivity() {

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

        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        toolbar.title = getString(
            if (existingSlug != null) R.string.editor_title_edit else R.string.editor_title_new,
        )
        toolbar.setNavigationOnClickListener { finish() }

        slugInput.setText(draft.slug)
        titleInput.setText(draft.title)
        tapInput.setText(draft.tapUrl)
        if (existingSlug != null) {
            slugInput.isEnabled = false
            slugInput.alpha = 0.6f
            findViewById<MaterialButton>(R.id.delete_btn).visibility = View.VISIBLE
        }

        findViewById<MaterialButton>(R.id.ai_btn).setOnClickListener { buildWithAi() }
        findViewById<MaterialButton>(R.id.add_block).setOnClickListener {
            drafts += DraftBlock(type = "line", text = "")
            renderBlocks()
        }
        findViewById<MaterialButton>(R.id.preview_btn).setOnClickListener { preview() }
        findViewById<MaterialButton>(R.id.save_btn).setOnClickListener { save() }
        findViewById<MaterialButton>(R.id.delete_btn).setOnClickListener { confirmDelete() }
        findViewById<MaterialButton>(R.id.upload_btn).setOnClickListener { upload() }

        renderBlocks()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun renderBlocks() {
        blocksContainer.removeAllViews()
        drafts.forEachIndexed { i, b -> blocksContainer.addView(buildBlockRow(i, b)) }
    }

    private fun buildBlockRow(index: Int, b: DraftBlock): View {
        val card = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(12) }
            setContentPadding(dp(16), dp(8), dp(8), dp(14))
        }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        card.addView(
            content,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val typeDropdown = materialDropdown(
            getString(R.string.editor_type_hint), Drafts.TYPES, b.type,
        ) { picked ->
            if (picked != b.type) {
                b.type = picked
                b.value = ""
                b.label = ""
                b.text = ""
                b.pct = "0"
                b.bold = false
                b.rowsText = ""
                b.tone = Tone.DEFAULT
                renderBlocks()
            }
        }
        header.addView(typeDropdown, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        header.addView(iconButton(R.drawable.ic_arrow_upward, "Move up") {
            if (index > 0) {
                val t = drafts[index - 1]
                drafts[index - 1] = drafts[index]
                drafts[index] = t
                renderBlocks()
            }
        })
        header.addView(iconButton(R.drawable.ic_arrow_downward, "Move down") {
            if (index < drafts.size - 1) {
                val t = drafts[index + 1]
                drafts[index + 1] = drafts[index]
                drafts[index] = t
                renderBlocks()
            }
        })
        header.addView(iconButton(R.drawable.ic_close, "Remove block") {
            drafts.removeAt(index)
            renderBlocks()
        })
        content.addView(header)

        fun addField(view: View) {
            content.addView(
                view,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(10) },
            )
        }

        when (b.type) {
            "big" -> {
                addField(textField("Big value (max 24 chars)", b.value) { b.value = it })
                addField(textField("Label (optional)", b.label) { b.label = it })
            }
            "line" -> {
                addField(textField("Text", b.text) { b.text = it })
                addField(toneRow(b) { checked -> b.bold = checked })
            }
            "progress" -> {
                addField(textField("Label", b.label) { b.label = it })
                addField(textField("Value 0–100", b.pct, InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL) { b.pct = it })
                addField(textField("Right-hand text (optional)", b.text) { b.text = it })
                addField(toneRow(b, null))
            }
            "rows" -> {
                addField(textField("One row per line:  key = value   (optionally end with  | warn)", b.rowsText, multiline = true) { b.rowsText = it })
            }
            "divider" -> {
                addField(TextView(this).apply {
                    text = "— hairline —"
                    setTextColor(0xFF8B949E.toInt())
                    setPadding(0, dp(6), 0, 0)
                })
            }
            "note" -> {
                addField(textField("Note text", b.text) { b.text = it })
                addField(toneRow(b, null))
            }
        }
        return card
    }

    private fun textField(
        hint: String,
        value: String,
        inputType: Int = InputType.TYPE_CLASS_TEXT,
        multiline: Boolean = false,
        onChange: (String) -> Unit,
    ): TextInputLayout {
        val til = TextInputLayout(this)
        til.boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        val et = TextInputEditText(this)
        et.inputType = if (multiline) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE else inputType
        if (multiline) {
            et.minLines = 2
            et.gravity = Gravity.TOP or Gravity.START
        }
        et.setText(value)
        et.addTextChangedListener(simpleWatcher { onChange(it) })
        til.addView(
            et,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        til.hint = hint
        return til
    }

    private fun materialDropdown(
        hint: String,
        options: List<String>,
        selected: String,
        onPick: (String) -> Unit,
    ): TextInputLayout {
        val til = TextInputLayout(this)
        til.boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        val ac = MaterialAutoCompleteTextView(this)
        ac.setAdapter(
            ArrayAdapter(this, android.R.layout.simple_list_item_1, options),
        )
        ac.inputType = InputType.TYPE_NULL
        ac.setText(selected, false)
        ac.setOnItemClickListener { _, _, position, _ -> onPick(options[position]) }
        til.addView(
            ac,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        til.endIconMode = TextInputLayout.END_ICON_DROPDOWN_MENU
        til.hint = hint
        return til
    }

    private fun iconButton(iconRes: Int, description: String, action: () -> Unit): MaterialButton {
        val btn = layoutInflater.inflate(R.layout.view_icon_button, null) as MaterialButton
        btn.setIconResource(iconRes)
        btn.contentDescription = description
        btn.setOnClickListener { action() }
        return btn
    }

    private fun toneRow(b: DraftBlock, bold: ((Boolean) -> Unit)?): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val toneIndex = b.tone.ordinal.coerceIn(0, Drafts.TONES.size - 1)
        val dropdown = materialDropdown(
            getString(R.string.editor_tone_hint), Drafts.TONES, Drafts.TONES[toneIndex],
        ) { picked ->
            val idx = Drafts.TONES.indexOf(picked).coerceAtLeast(0)
            b.tone = Tone.values()[idx.coerceIn(0, Tone.values().size - 1)]
        }
        row.addView(dropdown, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (bold != null) {
            val cb = MaterialCheckBox(this).apply {
                text = getString(R.string.editor_bold)
                isChecked = b.bold
                setOnCheckedChangeListener { _, checked -> bold(checked) }
            }
            row.addView(
                cb,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { marginStart = dp(8) },
            )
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
            status.text = "set a server URL in Settings first"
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
            status.text = "set a server URL in Settings first"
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
        MaterialAlertDialogBuilder(this)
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
