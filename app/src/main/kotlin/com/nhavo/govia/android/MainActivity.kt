package com.nhavo.govia.android

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import com.nhavo.govia.android.notify.AnnouncementManager
import com.nhavo.govia.android.ui.GoViaTheme
import com.nhavo.govia.android.watch.WatchSession
import com.nhavo.govia.android.ui.RootScreen
import com.nhavo.govia.core.search.SharedLink

class MainActivity : ComponentActivity() {
    private val vm: MapViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        L10n.apply(Prefs(this).language)
        WatchSession.get(this)   // starts listening to navigation right away, so the watch gets routes from any tab
        setContent { GoViaTheme { RootScreen(vm) } }
        if (savedInstanceState == null) {
            handleShare(intent)
            AnnouncementManager.handleNotificationIntent(this, intent)
        }
    }

    // iOS `appActive`: while the app is on screen the watch link connects and checks by itself.
    override fun onStart() {
        super.onStart()
        WatchSession.get(this).transport.setActive(true)
    }

    override fun onStop() {
        WatchSession.get(this).transport.setActive(false)
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShare(intent)
        AnnouncementManager.handleNotificationIntent(this, intent)
    }

    /**
     * Back in the app after copying a Google Maps link, a Plus Code or "lat, lng": offer to search it.
     * The clip text is read only when a new text clip appeared (its timestamp), so Android's
     * "pasted from your clipboard" note shows at most once per copy.
     */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        runCatching {
            val board = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val desc = board.primaryClipDescription ?: return
            if (!desc.hasMimeType("text/*")) return
            val stamp = if (android.os.Build.VERSION.SDK_INT >= 26) desc.timestamp else 0L
            val prefs = getSharedPreferences("clipboard_offer", MODE_PRIVATE)
            if (stamp != 0L && stamp == prefs.getLong("seen", -1L)) return
            prefs.edit().putLong("seen", stamp).apply()
            val text = board.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
            if (text.isNotEmpty() && text.length < 2_000 && SharedLink.looksShared(text)) vm.offerClipboard(text)
        }
    }

    /** Google Maps / Apple Maps > Share > GoVia: the text carries the place name and link. */
    private fun handleShare(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND || intent.type?.startsWith("text/") != true) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        if (text.isNotEmpty()) vm.openShared(text)
    }
}
