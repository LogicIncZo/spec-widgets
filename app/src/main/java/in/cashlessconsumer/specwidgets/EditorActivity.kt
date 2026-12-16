package `in`.cashlessconsumer.specwidgets

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.CircularProgressIndicator
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import org.json.JSONObject
import kotlin.concurrent.thread

/**
 * On-phone widget builder. Edits a local spec: title, optional tap URL and a flat list of
 * blocks. Saving writes JSON into prefs; no server is involved unless the user uploads.
 */
class EditorActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_SLUG = "slug"
        const val EXTRA_RESULT_SLUG = "result_slug"
    }

    private val drafts = mutableListOf<DraftBlock>()
    private var existingSlug: String? = null
    private var dirty = false
    private var building = false
    private var uploading = false

    private val previewHandler = Handler(Looper.getMainLooper())
    private val previewRunnable = Runnable { updatePreview() }

    private lateinit var toolbar: MaterialToolbar
    private lateinit var promptCard: View
    private lateinit var promptWrap: TextInputLayout
    private lateinit var promptInput: TextInputEditText
    private lateinit var aiBtn: MaterialButton
    private lateinit var aiProgress: CircularProgressIndicator
    private lateinit var titleWrap: TextInputLayout
    private lateinit var slugWrap: TextInputLayout
    private lateinit var tapWrap: TextInputLayout
    private lateinit var titleInput: TextInputEditText
    private lateinit var slugInput: TextInputEditText
    private lateinit var tapInput: TextInputEditText
    private lateinit var blocksContainer: LinearLayout
    private lateinit var previewContainer: FrameLayout
    private lateinit var scroll: ScrollView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_editor)

        toolbar = findViewById(R.id.toolbar)
        promptCard = findViewById(R.id.prompt_card)
        promptWrap = findViewById(R.id.prompt_wrap)
        promptInput = findViewById(R.id.prompt_input)
        aiBtn = findViewById(R.id.ai_btn)
        aiProgress = findViewById(R.id.ai_progress)
        titleWrap = findViewById(R.id.title_wrap)
        slugWrap = findViewById(R.id.slug_wrap)
        tapWrap = findViewById(R.id.tap_wrap)
        titleInput = findViewById(R.id.title_input)
        slugInput = findViewById(R.id.slug_input)
        tapInput = findViewById(R.id.tap_input)
        blocksContainer = findViewById(R.id.blocks_container)
        previewContainer = findViewById(R.id.preview_container)
        scroll = findViewById(R.id.scroll)

        existingSlug = intent?.getStringExtra(EXTRA_SLUG)?.takeIf { it.isNotBlank() }
        val saved = existingSlug?.let { Prefs.localSpec(this, it) }
        val draft = saved?.let { Drafts.parse(it, it) } ?: Draft(slug = existingSlug.orEmpty())
        drafts.addAll(draft.blocks)

        toolbar.title = getString(
            if (existingSlug != null) R.string.editor_title_edit else R.string.editor_title_new,
        )
        toolbar.setNavigationOnClickListener { attemptClose() }
        toolbar.inflateMenu(R.menu.menu_editor)
        toolbar.menu.findItem(R.id.action_delete)?.isVisible = existingSlug != null
        toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_upload -> {
                    upload()
                    true
                }
                R.id.action_delete -> {
                    confirmDelete()
                    true
                }
                else -> false
            }
        }

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    attemptClose()
                }
            },
        )

        titleInput.setText(draft.title)
        slugInput.setText(draft.slug)
        tapInput.setText(draft.tapUrl)

        promptCard.visibility = if (existingSlug == null) View.VISIBLE else View.GONE
        if (existingSlug == null) {
            slugWrap.visibility = View.GONE
        } else {
            slugInput.isEnabled = false
            slugInput.alpha = 0.7f
            slugWrap.helperText = getString(R.string.editor_slug_helper)
        }

        addWatcher(titleInput) {
            titleWrap.error = null
            markDirty()
            schedulePreview()
        }
        addWatcher(slugInput) {
            slugWrap.error = null
            markDirty()
            schedulePreview()
        }
        addWatcher(tapInput) {
            tapWrap.error = null
            markDirty()
            schedulePreview()
        }
        addWatcher(promptInput) {
            promptWrap.error = null
        }

        aiBtn.setOnClickListener { buildWithAi() }
        findViewById<MaterialButton>(R.id.add_block).setOnClickListener { showAddBlockDialog() }
        findViewById<MaterialButton>(R.id.save_btn).setOnClickListener { save() }

        renderBlocks()
        updatePreview()
        dirty = false
    }

    override fun onDestroy() {
        previewHandler.removeCallbacks(previewRunnable)
        super.onDestroy()
    }

    private fun markDirty() {
        dirty = true
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun addWatcher(edit: android.widget.EditText, after: (String) -> Unit) {
        edit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = after(s?.toString().orEmpty())
        })
    }

    private fun renderBlocks() {
        blocksContainer.removeAllViews()
        if (drafts.isEmpty()) {
            blocksContainer.addView(
                TextView(this).apply {
                    text = getString(R.string.editor_blocks_empty)
                    textSize = 14f
                    setTextColor(getColor(R.color.md_on_surface_variant))
                    setPadding(0, dp(12), 0, dp(4))
                },
            )
            return
        }
        drafts.forEachIndexed { i, b -> blocksContainer.addView(buildBlockRow(i, b)) }
    }

    private fun blockTypeLabel(type: String): String = when (type) {
        "big" -> getString(R.string.block_type_big)
        "line" -> getString(R.string.block_type_line)
        "progress" -> getString(R.string.block_type_progress)
        "rows" -> getString(R.string.block_type_rows)
        "divider" -> getString(R.string.block_type_divider)
        "note" -> getString(R.string.block_type_note)
        else -> type
    }

    private fun toneLabel(tone: Tone): String =
        tone.name.lowercase().replaceFirstChar { it.uppercase() }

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
        val typeLabels = Drafts.TYPES.map { blockTypeLabel(it) }
        val typeDropdown = materialDropdown(
            getString(R.string.editor_type_hint), typeLabels, blockTypeLabel(b.type),
        ) { picked ->
            val typeIndex = typeLabels.indexOf(picked).coerceAtLeast(0)
            val pickedType = Drafts.TYPES.getOrElse(typeIndex) { b.type }
            if (pickedType != b.type) {
                b.type = pickedType
                b.value = ""
                b.label = ""
                b.text = ""
                b.pct = "0"
                b.bold = false
                b.rowsText = ""
                b.tone = Tone.DEFAULT
                markDirty()
                renderBlocks()
                schedulePreview()
            }
        }
        header.addView(typeDropdown, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        header.addView(iconButton(R.drawable.ic_arrow_upward, getString(R.string.editor_move_up)) {
            if (index > 0) {
                val t = drafts[index - 1]
                drafts[index - 1] = drafts[index]
                drafts[index] = t
                markDirty()
                renderBlocks()
                schedulePreview()
            }
        }.apply { isEnabled = index > 0 })
        header.addView(iconButton(R.drawable.ic_arrow_downward, getString(R.string.editor_move_down)) {
            if (index < drafts.size - 1) {
                val t = drafts[index + 1]
                drafts[index + 1] = drafts[index]
                drafts[index] = t
                markDirty()
                renderBlocks()
                schedulePreview()
            }
        }.apply { isEnabled = index < drafts.size - 1 })
        header.addView(iconButton(R.drawable.ic_close, getString(R.string.editor_remove_block)) {
            if (index in drafts.indices) {
                drafts.removeAt(index)
                markDirty()
                renderBlocks()
                schedulePreview()
            }
        })
        content.addView(header)

        fun addField(view: View) {
            content.addView(
                view,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(10) },
            )
        }

        fun edited(update: (String) -> Unit): (String) -> Unit = { value ->
            update(value)
            markDirty()
            schedulePreview()
        }

        when (b.type) {
            "big" -> {
                addField(textField(getString(R.string.block_big_value), b.value, onChange = edited { b.value = it }))
                addField(textField(getString(R.string.block_label_optional), b.label, onChange = edited { b.label = it }))
            }
            "line" -> {
                addField(textField(getString(R.string.block_text), b.text, onChange = edited { b.text = it }))
                addField(toneRow(b) { checked ->
                    b.bold = checked
                    markDirty()
                    schedulePreview()
                })
            }
            "progress" -> {
                addField(textField(getString(R.string.block_progress_label), b.label, onChange = edited { b.label = it }))
                addField(
                    textField(
                        getString(R.string.block_progress_value),
                        b.pct,
                        InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL,
                        onChange = edited { b.pct = it },
                    ),
                )
                addField(textField(getString(R.string.block_progress_right), b.text, onChange = edited { b.text = it }))
                addField(toneRow(b, null))
            }
            "rows" -> {
                addField(
                    textField(
                        getString(R.string.block_rows_text),
                        b.rowsText,
                        multiline = true,
                        onChange = edited { b.rowsText = it },
                    ),
                )
            }
            "divider" -> {
                addField(
                    TextView(this).apply {
                        text = getString(R.string.block_divider_hint)
                        setTextColor(getColor(R.color.md_on_surface_variant))
                        setPadding(0, dp(6), 0, 0)
                    },
                )
            }
            "note" -> {
                addField(textField(getString(R.string.block_note_text), b.text, onChange = edited { b.text = it }))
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
        et.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = onChange(s?.toString().orEmpty())
        })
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
        val toneLabels = Tone.values().map { toneLabel(it) }
        val toneIndex = b.tone.ordinal.coerceIn(0, toneLabels.size - 1)
        val dropdown = materialDropdown(
            getString(R.string.editor_tone_hint), toneLabels, toneLabels[toneIndex],
        ) { picked ->
            val idx = toneLabels.indexOf(picked).coerceAtLeast(0)
            b.tone = Tone.values().getOrElse(idx) { Tone.DEFAULT }
            markDirty()
            schedulePreview()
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

    private fun currentDraft(slugOverride: String? = null): Draft = Draft(
        slug = slugOverride ?: slugInput.text.toString().trim(),
        title = titleInput.text.toString().trim(),
        tapUrl = tapInput.text.toString().trim(),
        blocks = drafts,
    )

    private fun resolvedSlug(): String {
        if (existingSlug != null) return slugInput.text.toString().trim()
        val generated = Drafts.slugify(titleInput.text.toString())
        slugInput.setText(generated)
        return generated
    }

    private fun schedulePreview() {
        previewHandler.removeCallbacks(previewRunnable)
        previewHandler.postDelayed(previewRunnable, 250)
    }

    private fun previewPlaceholder(textRes: Int): TextView =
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

    private fun updatePreview() {
        previewHandler.removeCallbacks(previewRunnable)
        val title = titleInput.text.toString().trim()
        val tap = tapInput.text.toString().trim()
        val rawSlug = if (existingSlug != null) slugInput.text.toString().trim() else title
        val slug = Drafts.slugify(rawSlug.ifBlank { "preview" })
        val draft = Draft(slug = slug, title = title, tapUrl = tap, blocks = drafts)
        val json = try {
            Drafts.toJson(draft)
        } catch (e: IllegalArgumentException) {
            null
        }
        val spec = json?.let { WidgetSpecParser.tryParse(it, slug) }
        previewContainer.removeAllViews()
        if (spec == null) {
            previewContainer.addView(previewPlaceholder(R.string.editor_preview_empty))
            return
        }
        try {
            val rv = BlockRenderer.render(spec, "", null, null)
            rv.apply(this, previewContainer)
        } catch (e: Exception) {
            previewContainer.removeAllViews()
            previewContainer.addView(previewPlaceholder(R.string.editor_preview_empty))
        }
    }

    private fun showAddBlockDialog() {
        val types = Drafts.TYPES
        val labels = types.map { blockTypeLabel(it) }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.editor_add_block_title)
            .setItems(labels) { _, which ->
                drafts += DraftBlock(type = types.getOrElse(which) { "line" })
                markDirty()
                renderBlocks()
                updatePreview()
                scroll.post { scroll.smoothScrollTo(0, blocksContainer.bottom) }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun refreshAll() {
        val mgr = android.appwidget.AppWidgetManager.getInstance(this)
        val ids = mgr.getAppWidgetIds(
            android.content.ComponentName(this, SpecWidgetProvider::class.java),
        )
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
            .put("device", "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}".trim())
            .put("device_model", android.os.Build.MODEL)
            .put("device_manufacturer", android.os.Build.MANUFACTURER)
            .put("android", android.os.Build.VERSION.RELEASE)
            .put("screen", screen)
            .toString()
    }

    private fun buildWithAi() {
        if (building) return
        val prompt = promptInput.text.toString().trim()
        if (prompt.isEmpty()) {
            promptWrap.error = getString(R.string.editor_ai_need_prompt)
            promptInput.requestFocus()
            return
        }
        promptWrap.error = null
        val base = Prefs.baseUrl(this)
        if (base.isBlank()) {
            snack(getString(R.string.editor_ai_need_server), getString(R.string.menu_settings)) {
                startActivity(Intent(this, SettingsActivity::class.java))
            }
            return
        }
        val slug = (existingSlug ?: slugInput.text.toString().trim())
            .takeIf { it.isNotEmpty() && Drafts.validSlug(it) } ?: ""
        val body = JSONObject()
            .put("prompt", prompt)
            .put("metadata", JSONObject(phoneMetadata()))
            .apply { if (slug.isNotEmpty()) put("slug", slug) }
            .toString()
        val token = Prefs.token(this)
        building = true
        aiBtn.isEnabled = false
        aiBtn.text = getString(R.string.editor_ai_building)
        aiProgress.visibility = View.VISIBLE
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
                    building = false
                    aiBtn.isEnabled = true
                    aiBtn.text = getString(R.string.editor_ai_build)
                    aiProgress.visibility = View.GONE
                    applyDraft(finalDraft)
                    val by = if (built.model.isBlank()) "agent" else built.model
                    snack(getString(R.string.editor_ai_success, by))
                }
            } catch (e: Exception) {
                runOnUiThread {
                    building = false
                    aiBtn.isEnabled = true
                    aiBtn.text = getString(R.string.editor_ai_build)
                    aiProgress.visibility = View.GONE
                    snack(
                        getString(R.string.editor_ai_failed, e.message ?: "request failed"),
                        getString(R.string.action_retry),
                    ) { buildWithAi() }
                }
            }
        }
    }

    private fun applyDraft(draft: Draft) {
        if (existingSlug == null) slugInput.setText(draft.slug)
        titleInput.setText(draft.title)
        tapInput.setText(draft.tapUrl)
        drafts.clear()
        drafts.addAll(draft.blocks)
        markDirty()
        renderBlocks()
        updatePreview()
    }

    private fun save() {
        val slug = resolvedSlug()
        if (!Drafts.validSlug(slug)) {
            snack(getString(R.string.editor_invalid_slug))
            return
        }
        if (existingSlug == null && Prefs.localSpec(this, slug) != null) {
            snack(getString(R.string.editor_slug_exists))
            return
        }
        val json = try {
            Drafts.toJson(currentDraft(slugOverride = slug))
        } catch (e: IllegalArgumentException) {
            snack(e.message ?: "invalid spec")
            return
        }
        Prefs.saveLocalSpec(this, slug, json)
        existingSlug = slug
        refreshAll()
        dirty = false
        setResult(RESULT_OK, Intent().putExtra(EXTRA_RESULT_SLUG, slug))
        Toast.makeText(this, R.string.editor_saved, Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun upload() {
        if (uploading) return
        val base = Prefs.baseUrl(this)
        if (base.isBlank()) {
            snack(getString(R.string.msg_set_server_first), getString(R.string.menu_settings)) {
                startActivity(Intent(this, SettingsActivity::class.java))
            }
            return
        }
        val slug = resolvedSlug()
        if (!Drafts.validSlug(slug)) {
            snack(getString(R.string.editor_invalid_slug))
            return
        }
        val json = try {
            Drafts.toJson(currentDraft(slugOverride = slug))
        } catch (e: IllegalArgumentException) {
            snack(e.message ?: "invalid spec")
            return
        }
        uploading = true
        toolbar.menu.findItem(R.id.action_upload)?.isEnabled = false
        snack(getString(R.string.editor_uploading))
        thread(name = "spec-widget-upload") {
            try {
                WidgetApi.putRaw(base, Prefs.token(this), slug, json)
                runOnUiThread {
                    uploading = false
                    toolbar.menu.findItem(R.id.action_upload)?.isEnabled = true
                    snack(getString(R.string.editor_uploaded, base))
                }
            } catch (e: Exception) {
                runOnUiThread {
                    uploading = false
                    toolbar.menu.findItem(R.id.action_upload)?.isEnabled = true
                    snack(
                        getString(R.string.editor_upload_failed, e.message ?: "request failed"),
                        getString(R.string.action_retry),
                    ) { upload() }
                }
            }
        }
    }

    private fun confirmDelete() {
        val slug = existingSlug ?: return
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.editor_delete_title)
            .setMessage(getString(R.string.editor_delete_message, slug))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.editor_delete_confirm) { _, _ ->
                Prefs.deleteLocalSpec(this, slug)
                clearBindings(slug)
                refreshAll()
                dirty = false
                setResult(RESULT_OK, Intent().putExtra(EXTRA_RESULT_SLUG, ""))
                finish()
            }
            .show()
    }

    private fun attemptClose() {
        if (!dirty) {
            finish()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.editor_discard_title)
            .setMessage(R.string.editor_discard_message)
            .setNegativeButton(R.string.editor_keep_editing, null)
            .setPositiveButton(R.string.editor_discard_confirm) { _, _ ->
                dirty = false
                finish()
            }
            .show()
    }

    private fun clearBindings(slug: String) {
        val mgr = android.appwidget.AppWidgetManager.getInstance(this)
        for (id in mgr.getAppWidgetIds(android.content.ComponentName(this, SpecWidgetProvider::class.java))) {
            if (Prefs.slug(this, id) == slug && Prefs.source(this, id) == Prefs.SOURCE_LOCAL) {
                Prefs.clear(this, id)
            }
        }
        if (Prefs.defaultSlug(this) == slug && Prefs.defaultSource(this) == Prefs.SOURCE_LOCAL) {
            Prefs.saveDefaultSlug(this, "")
            Prefs.saveDefaultSource(this, "")
        }
    }

    private fun snack(message: String, action: String? = null, onAction: (() -> Unit)? = null) {
        val bar = Snackbar.make(findViewById(android.R.id.content), message, Snackbar.LENGTH_LONG)
        if (action != null && onAction != null) bar.setAction(action) { onAction() }
        bar.show()
    }
}
