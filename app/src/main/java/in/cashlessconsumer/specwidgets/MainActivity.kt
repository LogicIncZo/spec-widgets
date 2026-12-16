package `in`.cashlessconsumer.specwidgets

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.snackbar.Snackbar
import java.io.File
import kotlin.concurrent.thread

/**
 * Launcher screen: the on-device widget library plus cached server widgets.
 * Widgets built on the phone open straight in the editor; server widgets are copied to the
 * phone before editing so no network is needed to draw them.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var localList: LinearLayout
    private lateinit var remoteList: LinearLayout
    private lateinit var localEmpty: TextView
    private lateinit var remoteEmpty: TextView
    private lateinit var serverUrl: TextView
    private lateinit var serverDetail: TextView
    private lateinit var updateCard: View
    private lateinit var updateTitle: TextView
    private lateinit var updateStatus: TextView
    private lateinit var updateBtn: MaterialButton
    private var pendingUpdate: Updater.Release? = null
    private var updateDownloading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        localList = findViewById(R.id.local_list)
        remoteList = findViewById(R.id.remote_list)
        localEmpty = findViewById(R.id.local_empty)
        remoteEmpty = findViewById(R.id.remote_empty)
        serverUrl = findViewById(R.id.server_url)
        serverDetail = findViewById(R.id.server_detail)
        updateCard = findViewById(R.id.update_card)
        updateTitle = findViewById(R.id.update_title)
        updateStatus = findViewById(R.id.update_status)
        updateBtn = findViewById(R.id.update_btn)

        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        toolbar.inflateMenu(R.menu.menu_main)
        toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_sync -> {
                    sync()
                    true
                }
                R.id.action_settings -> {
                    openSettings()
                    true
                }
                R.id.action_update -> {
                    maybeCheckUpdates(true)
                    true
                }
                else -> false
            }
        }

        findViewById<View>(R.id.server_settings).setOnClickListener { openSettings() }
        findViewById<ExtendedFloatingActionButton>(R.id.fab_new).setOnClickListener { openEditor(null) }
        updateBtn.setOnClickListener { installUpdate() }
    }

    override fun onResume() {
        super.onResume()
        render()
        maybeCheckUpdates(false)
    }

    private fun render() {
        val base = Prefs.baseUrl(this)
        serverUrl.text = base.ifBlank { getString(R.string.main_no_server) }
        val slug = Prefs.localSlugs(this)
        val remote = remoteChoices()
        serverDetail.text = when {
            base.isBlank() -> getString(R.string.main_server_hint)
            remote.isEmpty() -> getString(R.string.cfg_server_none_cached)
            else -> getString(R.string.cfg_server_cached, remote.size)
        }

        val inflater = LayoutInflater.from(this)

        localList.removeAllViews()
        localEmpty.visibility = if (slug.isEmpty()) View.VISIBLE else View.GONE
        for (s in slug) {
            val draft = Prefs.localSpec(this, s)?.let { Drafts.parse(it, s) }
            val title = draft?.title?.takeIf { it.isNotBlank() } ?: s
            val blocks = draft?.blocks?.size ?: 0
            val card = inflater.inflate(R.layout.item_widget_card, localList, false)
            card.findViewById<TextView>(R.id.card_title).text = title
            card.findViewById<TextView>(R.id.card_slug).text = s
            card.findViewById<TextView>(R.id.card_meta).text =
                resources.getQuantityString(R.plurals.card_local_meta, blocks, blocks)
            val badge = card.findViewById<Chip>(R.id.card_badge)
            badge.text = getString(R.string.badge_phone)
            badge.isClickable = false
            badge.isFocusable = false
            card.setOnClickListener { openEditor(s) }
            localList.addView(card)
        }

        remoteList.removeAllViews()
        remoteEmpty.visibility = if (remote.isEmpty()) View.VISIBLE else View.GONE
        for (e in remote) {
            val card = inflater.inflate(R.layout.item_widget_card, remoteList, false)
            card.findViewById<TextView>(R.id.card_title).text = e.title.ifBlank { e.slug }
            card.findViewById<TextView>(R.id.card_slug).text = e.toString()
            card.findViewById<TextView>(R.id.card_meta).text = getString(R.string.card_remote_meta)
            val badge = card.findViewById<Chip>(R.id.card_badge)
            badge.text = getString(R.string.badge_server)
            badge.isClickable = false
            badge.isFocusable = false
            card.setOnClickListener { copyRemote(e) }
            remoteList.addView(card)
        }
    }

    private fun remoteChoices(): List<WidgetApi.Entry> {
        val body = Prefs.listCache(this) ?: return emptyList()
        return try {
            WidgetApi.parseList(body)
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun openEditor(slug: String?) {
        val i = Intent(this, EditorActivity::class.java)
        if (slug != null) i.putExtra(EditorActivity.EXTRA_SLUG, slug)
        startActivity(i)
    }

    private fun openSettings() {
        startActivity(Intent(this, SettingsActivity::class.java))
    }

    private fun copyRemote(entry: WidgetApi.Entry) {
        val base = Prefs.baseUrl(this)
        if (base.isBlank()) {
            snack(getString(R.string.msg_set_server_first))
            return
        }
        thread(name = "spec-widgets-copy") {
            try {
                val raw = WidgetApi.fetchRaw(base, Prefs.token(this), entry.slug)
                Prefs.saveLocalSpec(this, entry.slug, raw)
                runOnUiThread { openEditor(entry.slug) }
            } catch (e: Exception) {
                runOnUiThread { snack(getString(R.string.msg_copy_failed, e.message ?: "request failed")) }
            }
        }
    }

    private fun sync() {
        val base = Prefs.baseUrl(this)
        if (base.isBlank()) {
            snack(getString(R.string.msg_set_server_first))
            return
        }
        val token = Prefs.token(this)
        thread(name = "spec-widgets-sync") {
            try {
                val body = WidgetApi.listRaw(base, token)
                Prefs.saveList(this, body)
                val count = WidgetApi.parseList(body).size
                runOnUiThread {
                    render()
                    snack(getString(R.string.msg_sync_done, count))
                }
            } catch (e: Exception) {
                runOnUiThread { snack(getString(R.string.msg_sync_failed, e.message ?: "request failed")) }
            }
        }
    }

    private fun maybeCheckUpdates(manual: Boolean) {
        val last = Prefs.lastUpdateCheck(this)
        if (!manual && System.currentTimeMillis() - last < 6 * 60 * 60 * 1000L) return
        if (manual) snack(getString(R.string.update_checking))
        thread(name = "spec-widgets-update") {
            try {
                Prefs.saveLastUpdateCheck(this, System.currentTimeMillis())
                val rel = Updater.check(this)
                runOnUiThread {
                    if (rel != null) showUpdate(rel)
                    else if (manual) snack(getString(R.string.update_none))
                }
            } catch (e: Exception) {
                if (manual) runOnUiThread {
                    snack(getString(R.string.update_check_failed, e.message ?: "request failed"))
                }
            }
        }
    }

    private fun showUpdate(rel: Updater.Release) {
        pendingUpdate = rel
        updateTitle.text = getString(R.string.update_available, rel.versionName)
        updateStatus.text = getString(R.string.update_ready)
        updateBtn.text = getString(R.string.update_install_btn)
        updateBtn.isEnabled = !updateDownloading
        updateCard.visibility = View.VISIBLE
    }

    private fun installUpdate() {
        val rel = pendingUpdate ?: return
        if (updateDownloading) return
        if (!packageManager.canRequestPackageInstalls()) {
            updateStatus.text = getString(R.string.update_need_permission)
            startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")),
            )
            return
        }
        updateDownloading = true
        updateBtn.isEnabled = false
        updateStatus.text = getString(R.string.update_downloading)
        thread(name = "spec-widgets-update-dl") {
            try {
                val file = Updater.download(rel.apkUrl, File(cacheDir, "updates"))
                runOnUiThread {
                    updateDownloading = false
                    updateBtn.isEnabled = true
                    updateStatus.text = getString(R.string.update_downloaded)
                    installApk(file)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    updateDownloading = false
                    updateBtn.isEnabled = true
                    updateStatus.text = getString(R.string.update_download_failed, e.message ?: "download failed")
                }
            }
        }
    }

    private fun installApk(file: File) {
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.updates", file)
            val i = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(i)
        } catch (e: Exception) {
            updateStatus.text = getString(R.string.update_install_failed, e.message ?: "installer unavailable")
        }
    }

    private fun snack(message: String) {
        Snackbar.make(findViewById(android.R.id.content), message, Snackbar.LENGTH_SHORT).show()
    }
}
