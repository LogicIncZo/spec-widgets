package `in`.cashlessconsumer.specwidgets

import android.os.Bundle
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import kotlin.concurrent.thread

/** Server URL + token settings, with a connection test that caches the widget list. */
class SettingsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        toolbar.setNavigationOnClickListener { finish() }

        val serverInput = findViewById<EditText>(R.id.server_input)
        val tokenInput = findViewById<EditText>(R.id.token_input)
        val status = findViewById<TextView>(R.id.status)

        serverInput.setText(Prefs.baseUrl(this))
        tokenInput.setText(Prefs.token(this).orEmpty())

        findViewById<MaterialButton>(R.id.test_btn).setOnClickListener {
            val base = serverInput.text.toString().trim()
            val token = tokenInput.text.toString().trim()
            if (base.isEmpty()) {
                status.text = getString(R.string.msg_set_server_first)
                return@setOnClickListener
            }
            status.text = getString(R.string.settings_testing)
            thread(name = "spec-widgets-test") {
                try {
                    val body = WidgetApi.listRaw(base, token.ifBlank { null })
                    Prefs.saveList(this, body)
                    val count = WidgetApi.parseList(body).size
                    runOnUiThread { status.text = getString(R.string.settings_test_ok, count) }
                } catch (e: Exception) {
                    runOnUiThread {
                        status.text = getString(R.string.settings_test_failed, e.message ?: "request failed")
                    }
                }
            }
        }

        findViewById<MaterialButton>(R.id.save_btn).setOnClickListener {
            Prefs.saveBaseUrl(this, serverInput.text.toString())
            Prefs.saveToken(this, tokenInput.text.toString())
            status.text = getString(R.string.settings_saved)
            finish()
        }
    }
}
