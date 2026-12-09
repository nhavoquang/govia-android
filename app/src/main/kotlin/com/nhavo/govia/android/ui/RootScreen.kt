package com.nhavo.govia.android.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.nhavo.govia.android.L
import com.nhavo.govia.android.MapViewModel
import com.nhavo.govia.android.Prefs
import com.nhavo.govia.android.pro.ProStore
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

enum class AppTab { MAP, WATCH, SETTINGS }

/** Three tabs like iOS (Đồng hồ / Bản đồ / Cài đặt). The map stays alive under the other two. */
@Composable
fun RootScreen(vm: MapViewModel) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var onboarded by rememberSaveable { mutableStateOf(Prefs(context).onboardingDone) }
    // iOS onboarding: privacy, watch, then the Pro paywall as the last step.
    var paywallStep by rememberSaveable { mutableStateOf(false) }
    if (!onboarded) {
        if (!paywallStep) OnboardingScreen(onFinish = { paywallStep = true })
        else PaywallScreen(onClose = { Prefs(context).onboardingDone = true; onboarded = true })
        return
    }
    val pro by remember { ProStore.get(context) }.state.collectAsState()
    if (pro.showPaywall) {
        Dialog(
            onDismissRequest = { ProStore.get(context).showPaywall(false) },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) { PaywallScreen(onClose = {}) }
    }
    var tab by rememberSaveable { mutableStateOf(AppTab.MAP) }
    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == AppTab.WATCH, onClick = { tab = AppTab.WATCH },
                    icon = { Icon(Icons.Filled.Watch, contentDescription = null) }, label = { Text(L("Đồng hồ", "Watch")) },
                )
                NavigationBarItem(
                    selected = tab == AppTab.MAP, onClick = { tab = AppTab.MAP },
                    icon = { Icon(Icons.Filled.Map, contentDescription = null) }, label = { Text(L("Bản đồ", "Map")) },
                )
                NavigationBarItem(
                    selected = tab == AppTab.SETTINGS, onClick = { tab = AppTab.SETTINGS },
                    icon = { Icon(Icons.Filled.Settings, contentDescription = null) }, label = { Text(L("Cài đặt", "Settings")) },
                )
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            MapScreen(vm)
            if (tab != AppTab.MAP) {
                Surface(Modifier.fillMaxSize()) {
                    if (tab == AppTab.WATCH) WatchScreen(openMap = { tab = AppTab.MAP }) else SettingsScreen()
                }
            }
        }
    }
}
