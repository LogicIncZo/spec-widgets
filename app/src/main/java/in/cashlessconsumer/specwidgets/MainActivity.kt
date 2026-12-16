package `in`.cashlessconsumer.specwidgets

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.progressindicator.LinearProgressIndicator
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
    private lateinit var localEmptyCard: View
    private lateinit var remoteEmptyCard: View
    private lateinit var remoteEmptyTitle: TextView
    private lateinit var remoteEmptyBody: TextView
    private lateinit var remoteEmptyBtn: MaterialButton
    private lateinit var serverUrl: TextView
    private lateinit var serverDetail: TextView
    private lateinit var serverIcon: ImageView
    private lateinit var syncProgress: LinearProgressIndicator
    private lateinit var syncBtn: MaterialButton
    private lateinit var updateCard: View
    private lateinit var updateTitle: TextView
    private lateinit var updateStatus: TextView
    private lateinit var updateBtn: MaterialButton
    private lateinit var toolbar: MaterialToolbar
    private var pendingUpdate: Updater.Release? = null
    private var updateDownloading = false
    private var syncing = false
    private var copying = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        localList = findViewById(R.id.local_list)
        remoteList = findViewById(R.id.remote_list)
        localEmptyCard = findViewById(R.id.local_empty_card)
        remoteEmptyCard = findViewById(R.id.remote_empty_card)
        remoteEmptyTitle = findViewById(R.id.remote_empty_title)
        remoteEmptyBody = findViewById(R.id.remote_empty_body)
        remoteEmptyBtn = findViewById(R.id.remote_empty_btn)
        serverUrl = findViewById(R.id.server_url)
        serverDetail = findViewById(R.id.server_detail)
        serverIcon = findViewById(R.id.server_icon)
        syncProgress = findViewById(R.id.sync_progress)
        syncBtn = findViewById(R.id.sync_btn)
        updateCard = findViewById(R.id.update_card)
        updateTitle = findViewById(R.id.update_title)
        updateStatus = findViewById(R.id.update_status)
        updateBtn = findViewById(R.id.update_btn)

        toolbar = findViewById(R.id.toolbar)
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
        findViewById<View>(R.id.local_empty_btn).setOnClickListener { openEditor(null) }
        syncBtn.setOnClickListener { sync() }
        updateBtn.setOnClickListener { installUpdate() }
    }

    override fun onResume() {
        super.onResume()
        render()
        maybeCheckUpdates(false)
    }

    private fun setSyncing(on: Boolean) {
        syncing = on
        syncProgress.visibility = if (on) View.VISIBLE else View.GONE
        syncBtn.isEnabled = !on
        toolbar.menu.findItem(R.id.action_sync)?.isEnabled = !on
    }

    private fun render() {
        val base = Prefs.baseUrl(this)
        serverUrl.text = base.ifBlank { getString(R.string.main_no_server) }
        serverIcon.alpha = if (base.isBlank()) 0.5f else 1f
        val slugs = Prefs.localSlugs(this)
        val remote = remoteChoices()
        val syncedAt = Prefs.listSyncedAt(this)
        serverDetail.text = when {
            base.isBlank() -> getString(R.string.main_server_hint)
            remote.isEmpty() && syncedAt == 0L -> getString(R.string.cfg_server_none_cached)
            syncedAt > 0L -> getString(
                R.string.main_server_meta,
                remote.size,
                DateUtils.getRelativeTimeSpanString(syncedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS),
            )
            else -> getString(R.string.cfg_server_cached, remote.size)
        }

        val inflater = LayoutInflater.from(this)

        localList.removeAllViews()
        localEmptyCard.visibility = if (slugs.isEmpty()) View.VISIBLE else View.GONE
        for (s in slugs) {
            val draft = Prefs.localSpec(this, s)?.let { Drafts.parse(it, s) }
            val title = draft?.title?.takeIf { it.isNotBlank() } ?: s
            val blocks = draft?.blocks?.size ?: 0
            val card = inflater.inflate(R.layout.item_widget_card, localList, false)
            card.findViewById<TextView>(R.id.card_title).text = title
            val slugView = card.findViewById<TextView>(R.id.card_slug)
            slugView.text = s
            slugView.visibility = if (title == s) View.GONE else View.VISIBLE
            card.findViewById<TextView>(R.id.card_meta).text =
                resources.getQuantityString(R.plurals.card_local_meta, blocks, blocks)
            card.setOnClickListener { openEditor(s) }
            localList.addView(card)
        }

        remoteList.removeAllViews()
        remoteEmptyCard.visibility = if (remote.isEmpty()) View.VISIBLE else View.GONE
        if (remote.isEmpty()) {
            if (base.isBlank()) {
                remoteEmptyTitle.text = getString(R.string.main_remote_empty_title)
                remoteEmptyBody.text = getString(R.string.main_remote_empty_body)
                remoteEmptyBtn.text = getString(R.string.main_remote_empty_action)
                remoteEmptyBtn.setOnClickListener { openSettings() }
            } else if (syncedAt == 0L) {
                remoteEmptyTitle.text = getString(R.string.main_remote_never_title)
                remoteEmptyBody.text = getString(R.string.main_remote_never_body)
                remoteEmptyBtn.text = getString(R.string.main_remote_sync_now)
                remoteEmptyBtn.setOnClickListener { sync() }
            } else {
                remoteEmptyTitle.text = getString(R.string.main_remote_synced_empty_title)
                remoteEmptyBody.text = getString(R.string.main_remote_synced_empty_body)
                remoteEmptyBtn.text = getString(R.string.main_remote_sync_now)
                remoteEmptyBtn.setOnClickListener { sync() }
            }
        }
        for (e in remote) {
            val card = inflater.inflate(R.layout.item_widget_card, remoteList, false)
            card.findViewById<TextView>(R.id.card_title).text = e.title.ifBlank { e.slug }
            val slugView = card.findViewById<TextView>(R.id.card_slug)
            slugView.text = e.slug
            slugView.visibility = if ((e.title.ifBlank { e.slug }) == e.slug) View.GONE else View.VISIBLE
            card.findViewById<TextView>(R.id.card_meta).text = getString(R.string.card_remote_meta)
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
        if (copying) return
        val base = Prefs.baseUrl(this)
        if (base.isBlank()) {
            snack(getString(R.string.msg_set_server_first))
            return
        }
        copying = true
        snack(getString(R.string.cfg_copying))
        thread(name = "spec-widgets-copy") {
            try {
                val raw = WidgetApi.fetchRaw(base, Prefs.token(this), entry.slug)
                Prefs.saveLocalSpec(this, entry.slug, raw)
                runOnUiThread {
                    copying = false
                    openEditor(entry.slug)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    copying = false
                    snack(
                        getString(R.string.msg_copy_failed, e.message ?: "request failed"),
                        getString(R.string.action_retry),
                    ) { copyRemote(entry) }
                }
            }
        }
    }

    private fun sync() {
        if (syncing) return
        val base = Prefs.baseUrl(this)
        if (base.isBlank()) {
            snack(getString(R.string.msg_set_server_first), getString(R.string.menu_settings)) { openSettings() }
            return
        }
        val token = Prefs.token(this)
        setSyncing(true)
        thread(name = "spec-widgets-sync") {
            try {
                val body = WidgetApi.listRaw(base, token)
                Prefs.saveList(this, body)
                val count = WidgetApi.parseList(body).size
                runOnUiThread {
                    setSyncing(false)
                    render()
                    snack(getString(R.string.msg_sync_done, count))
                }
            } catch (e: Exception) {
                runOnUiThread {
                    setSyncing(false)
                    snack(
                        getString(R.string.msg_sync_failed, e.message ?: "request failed"),
                        getString(R.string.action_retry),
                    ) { sync() }
                }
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

    private fun snack(message: String, action: String? = null, onAction: (() -> Unit)? = null) {
        val bar = Snackbar.make(findViewById(android.R.id.content), message, Snackbar.LENGTH_LONG)
        if (action != null && onAction != null) bar.setAction(action) { onAction() }
        bar.show()
    }
}
