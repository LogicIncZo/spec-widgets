package `in`.cashlessconsumer.specwidgets

import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.CircularProgressIndicator
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputLayout
import kotlin.concurrent.thread

/** Server URL + token settings, with a connection test that caches the widget list. */
class SettingsActivity : AppCompatActivity() {

    private var testing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        toolbar.setNavigationOnClickListener { finish() }

        val serverWrap = findViewById<TextInputLayout>(R.id.server_wrap)
        val serverInput = findViewById<EditText>(R.id.server_input)
        val tokenInput = findViewById<EditText>(R.id.token_input)
        val testBtn = findViewById<MaterialButton>(R.id.test_btn)
        val saveBtn = findViewById<MaterialButton>(R.id.save_btn)
        val progress = findViewById<CircularProgressIndicator>(R.id.settings_progress)
        val status = findViewById<TextView>(R.id.status)

        serverInput.setText(Prefs.baseUrl(this))
        tokenInput.setText(Prefs.token(this).orEmpty())

        serverInput.addTextChangedListener(simpleWatcher { serverWrap.error = null })
        tokenInput.addTextChangedListener(simpleWatcher {})
        tokenInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                save(serverWrap, serverInput, tokenInput)
                true
            } else {
                false
            }
        }

        fun setTesting(on: Boolean) {
            testing = on
            testBtn.isEnabled = !on
            saveBtn.isEnabled = !on
            progress.visibility = if (on) View.VISIBLE else View.GONE
        }

        testBtn.setOnClickListener {
            if (testing) return@setOnClickListener
            val base = normalizeUrl(serverInput.text.toString())
            if (base == null) {
                serverWrap.error = getString(R.string.settings_invalid_url)
                serverInput.requestFocus()
                return@setOnClickListener
            }
            serverWrap.error = null
            val token = tokenInput.text.toString().trim()
            setTesting(true)
            status.setTextColor(getColor(R.color.md_on_surface_variant))
            status.text = getString(R.string.settings_testing)
            thread(name = "spec-widgets-test") {
                try {
                    val body = WidgetApi.listRaw(base, token.ifBlank { null })
                    Prefs.saveList(this, body)
                    val count = WidgetApi.parseList(body).size
                    runOnUiThread {
                        setTesting(false)
                        status.setTextColor(getColor(R.color.md_secondary))
                        status.text = getString(R.string.settings_test_ok, count)
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        setTesting(false)
                        status.setTextColor(getColor(R.color.md_error))
                        status.text = getString(R.string.settings_test_failed, e.message ?: "request failed")
                        Snackbar.make(findViewById(android.R.id.content),
                            getString(R.string.settings_test_failed, e.message ?: "request failed"),
                            Snackbar.LENGTH_LONG)
                            .setAction(R.string.action_retry) { testBtn.performClick() }
                            .show()
                    }
                }
            }
        }

        saveBtn.setOnClickListener {
            if (testing) return@setOnClickListener
            save(serverWrap, serverInput, tokenInput)
        }
    }

    private fun save(
        serverWrap: TextInputLayout,
        serverInput: EditText,
        tokenInput: EditText,
    ) {
        val base = normalizeUrl(serverInput.text.toString())
        if (base == null) {
            serverWrap.error = getString(R.string.settings_invalid_url)
            serverInput.requestFocus()
            return
        }
        serverWrap.error = null
        val token = tokenInput.text.toString().trim()
        val baseChanged = base != Prefs.baseUrl(this)
        val tokenChanged = token != Prefs.token(this).orEmpty()
        Prefs.saveBaseUrl(this, base)
        Prefs.saveToken(this, token)
        if (baseChanged || tokenChanged) Prefs.clearListCache(this)
        Toast.makeText(this, R.string.settings_saved, Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun normalizeUrl(raw: String): String? {
        var s = raw.trim()
        if (s.isEmpty()) return null
        if (!s.startsWith("http://", ignoreCase = true) && !s.startsWith("https://", ignoreCase = true)) {
            s = "https://$s"
        }
        val uri = Uri.parse(s)
        if (uri.host.isNullOrBlank()) return null
        return s.trimEnd('/')
    }

    private fun simpleWatcher(after: (String) -> Unit) = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) = after(s?.toString().orEmpty())
    }
}
