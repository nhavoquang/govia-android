package com.nhavo.govia.android.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nhavo.govia.android.watch.WatchSession
import com.nhavo.govia.watch.LinkState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.Icon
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
import com.nhavo.govia.android.notify.AnnouncementManager
import com.nhavo.govia.android.pro.ProStore
import androidx.compose.runtime.LaunchedEffect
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
    LaunchedEffect(Unit) { AnnouncementManager.startIfReady(context) }
    val ann by AnnouncementManager.state.collectAsState()
    ann.activeAnnouncement?.let { item ->
        AnnouncementSheet(
            item = item,
            bitmap = ann.activeBitmap,
            isLoadingImage = ann.isLoadingImage,
            onDismiss = { AnnouncementManager.dismissSheet() },
        )
    }
    if (pro.showPaywall) {
        Dialog(
            onDismissRequest = { ProStore.get(context).showPaywall(false) },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) { PaywallScreen(onClose = {}) }
    }
    var tab by rememberSaveable { mutableStateOf(AppTab.MAP) }
    var recenter by remember { mutableStateOf(0) }   // each tap on the Map tab flies the map to where you are
    // Like iOS: the tab bar floats over everything and goes away while the keyboard is up.
    val keyboardUp = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val link by remember { WatchSession.get(context) }.transport.state.collectAsState()
    Box(Modifier.fillMaxSize()) {
        // The map stays alive under the other two tabs, so it keeps its camera and route.
        MapScreen(vm, bottomInset = if (keyboardUp) 0.dp else TabBarClearance, recenter = recenter)
        if (tab != AppTab.MAP) {
            GoViaPageBackground {
                Box(Modifier.fillMaxSize().statusBarsPadding()) {
                    if (tab == AppTab.WATCH) WatchScreen(openMap = { tab = AppTab.MAP }) else SettingsScreen()
                }
            }
        }
        if (!keyboardUp) {
            FloatingTabBar(
                tab = tab, onSelect = { if (it == AppTab.MAP) recenter++; tab = it }, link = link,
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 14.dp),
            )
        }
    }
}

/** Unselected tabs are icons only; the selected one grows into a pill with its name (iOS `FloatingTabBar`). */
@Composable
private fun FloatingTabBar(tab: AppTab, onSelect: (AppTab) -> Unit, link: LinkState, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.padding(horizontal = 20.dp),
        shape = CircleShape, color = scheme.surface.copy(alpha = 0.96f), shadowElevation = 14.dp,
        border = BorderStroke(1.dp, scheme.outlineVariant),
    ) {
        Row(Modifier.padding(6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            val dot = when (link) {
                LinkState.Connected -> Color(0xFF34C759)
                is LinkState.Error -> GoViaColors.Danger
                else -> GoViaColors.Warn
            }
            TabItem(AppTab.WATCH, tab, L("Đồng hồ", "Watch"), Icons.Filled.Watch, dot, onSelect)
            TabItem(AppTab.MAP, tab, L("Bản đồ", "Map"), Icons.Filled.Map, null, onSelect)
            TabItem(AppTab.SETTINGS, tab, L("Cài đặt", "Settings"), Icons.Filled.Settings, null, onSelect)
        }
    }
}

@Composable
private fun TabItem(value: AppTab, current: AppTab, title: String, icon: ImageVector, badge: Color?, onSelect: (AppTab) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val selected = value == current
    Row(
        Modifier.height(48.dp).clip(CircleShape)
            .background(if (selected) scheme.onSurface.copy(alpha = 0.10f) else Color.Transparent)
            .clickable { onSelect(value) }
            .padding(horizontal = if (selected) 20.dp else 18.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box {
            Icon(icon, contentDescription = title, Modifier.size(24.dp), tint = if (selected) scheme.onSurface else scheme.onSurfaceVariant)
            if (badge != null) Box(
                Modifier.align(Alignment.TopEnd).offset(x = 3.dp, y = (-2).dp).size(9.dp)
                    .background(scheme.surface, CircleShape).padding(1.5.dp).background(badge, CircleShape),
            )
        }
        if (selected) Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, color = scheme.onSurface)
    }
}
