package com.nhavo.govia.android

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import com.nhavo.govia.android.ui.GoViaTheme
import com.nhavo.govia.android.watch.WatchSession
import com.nhavo.govia.android.ui.RootScreen

class MainActivity : ComponentActivity() {
    private val vm: MapViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        L10n.apply(Prefs(this).language)
        WatchSession.get(this)   // starts listening to navigation right away, so the watch gets routes from any tab
        setContent { GoViaTheme { RootScreen(vm) } }
        if (savedInstanceState == null) handleShare(intent)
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
    }

    /** Google Maps / Apple Maps > Share > GoVia: the text carries the place name and link. */
    private fun handleShare(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND || intent.type?.startsWith("text/") != true) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        if (text.isNotEmpty()) vm.openShared(text)
    }
}
