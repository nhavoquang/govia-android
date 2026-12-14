package com.nhavo.govia.android.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nhavo.govia.android.L
import com.nhavo.govia.android.L10n
import com.nhavo.govia.android.Prefs
import com.nhavo.govia.android.nav.NavEngine
import com.nhavo.govia.android.pro.ProStore
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.Icon
import com.nhavo.govia.android.watch.WatchSession
import com.nhavo.govia.core.model.TravelMode
import com.nhavo.govia.core.watchproto.WatchConfig

/**
 * Settings tab: language and the watch app settings that travel in `cfg`, including the HUD layout editor.
 */
@Composable
fun SettingsScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val session = remember { WatchSession.get(context) }
    val store = session.settings
    val engine = remember { NavEngine.get(context) }
    val prefs by store.prefs.collectAsState()
    val c = prefs.config
    fun cfg(change: (WatchConfig) -> WatchConfig) = store.update { it.copy(config = change(it.config)) }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(L("Cài đặt", "Settings"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)

        ProRow()

        Section(L("BẢN ĐỒ VIỆT NAM NGOẠI TUYẾN", "OFFLINE VIETNAM MAPS")) {
            OfflineMapSection()
        }

        Section(L("NGÔN NGỮ", "LANGUAGE")) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = L10n.vietnamese, onClick = { setLanguage(context, "vi"); store.markNeedsSync() }, label = { Text("Tiếng Việt") })
                FilterChip(selected = !L10n.vietnamese, onClick = { setLanguage(context, "en"); store.markNeedsSync() }, label = { Text("English") })
            }
        }

        Section(L("ĐỒNG HỒ", "WATCH")) {
            Switch2(L("Tự bắt đầu khi nhận lộ trình", "Start automatically on a route"), c.autoStart) { v -> cfg { it.copy(autoStart = v) } }
            Switch2(L("Rung khi tới chỗ rẽ", "Vibrate at turns"), c.vibrate) { v -> cfg { it.copy(vibrate = v) } }
            Switch2(L("Giữ sáng màn hình", "Keep the screen on"), c.keepScreenOn) { v -> cfg { it.copy(keepScreenOn = v) } }
            Switch2(L("Hiện giờ", "Show the time"), c.showClock) { v -> cfg { it.copy(showClock = v) } }
            Switch2(L("Hiện tên đường", "Show street names"), prefs.showStreetNames) { v -> store.update { it.copy(showStreetNames = v) } }
            Switch2(L("Hiện giới hạn tốc độ", "Show the speed limit"), prefs.showSpeedLimit) { v -> store.update { it.copy(showSpeedLimit = v) } }
            val modes = c.availableModes
            fun modeLabel(m: WatchConfig.ViewMode) = when (m) {
                WatchConfig.ViewMode.VECTOR_2D -> "2D Vector"
                WatchConfig.ViewMode.COCKPIT_25D -> "2.5D"
                WatchConfig.ViewMode.TEXT_ONLY -> L("Chữ", "Text")
                WatchConfig.ViewMode.BIG_PICTURE -> "2D HD"
            }
            Choice(L("Chế độ trên đồng hồ", "Watch display"), modes.map(::modeLabel), modes.indexOf(c.viewMode).coerceAtLeast(0)) { i ->
                cfg { it.copy(viewMode = modes[i]) }
            }
            if (c.viewMode == WatchConfig.ViewMode.BIG_PICTURE) {
                val styles = WatchConfig.HdMapStyle.entries
                val names = listOf(L("Tối đơn giản", "Simple Dark"), L("Hiện đại tối", "Modern Dark"), L("Hiện đại sáng", "Modern Light"),
                    L("Sáng đơn giản", "Simple Light"), L("Vệ tinh", "Satellite"))
                Choice(L("Kiểu bản đồ 2D HD", "2D HD map style"), names, styles.indexOf(c.hdStyle)) { i -> cfg { it.copy(hdStyle = styles[i]) } }
            }
            if (c.viewMode == WatchConfig.ViewMode.VECTOR_2D) {
                Choice(L("Tốc độ vẽ 2D", "2D frame rate"), listOf(L("Tự động", "Auto"), "10 FPS", "3-4 FPS"), c.vecDt) { i -> cfg { it.copy(vecDt = i) } }
            }
        }

        Section(L("BẢN ĐỒ TRÊN ĐỒNG HỒ", "WATCH MAP")) {
            Choice(L("Độ xa", "Zoom"), listOf(L("Gần", "Near"), L("Vừa", "Medium"), L("Xa", "Far")), c.zoom) { i -> cfg { it.copy(zoom = i) } }
            Choice(L("Màu bản đồ", "Map theme"), listOf(L("Tối", "Dark"), L("Sáng", "Light")), if (c.theme == "light") 1 else 0) { i ->
                cfg { it.copy(theme = if (i == 1) "light" else "dark") }
            }
            Choice(L("Chi tiết đường", "Road detail"), listOf(L("Nhẹ (Fit 3/4)", "Light"), L("Vừa", "Medium"), L("Đầy đủ (GT)", "Full (GT)")), c.roadDetail.value) { i ->
                cfg { it.copy(roadDetail = WatchConfig.RoadDetail.entries[i]) }
            }
            if (c.roadDetail == WatchConfig.RoadDetail.FULL) {
                Switch2(L("Khối nhà phẳng 2D (GT)", "2D building blocks (GT)"), c.showBlocks) { v -> cfg { it.copy(showBlocks = v) } }
                Switch2(L("Cảnh báo camera / đèn đỏ (GT)", "Camera / signal alerts (GT)"), c.showAlerts) { v -> cfg { it.copy(showAlerts = v) } }
                Switch2(L("Nút +/- trên mặt tròn 466", "+/- buttons on 466 round face"), c.showZoomCtrl) { v -> cfg { it.copy(showZoomCtrl = v) } }
            }
        }

        Section(L("BỐ CỤC ĐỒNG HỒ", "WATCH LAYOUT")) {
            HudLayoutPicker(store, prefs.showSpeedLimit)
            WristAnglePicker(store)
        }

        Section(L("CHỈ ĐƯỜNG", "NAVIGATION")) {
            val nav by engine.state.collectAsState()
            Choice(L("Phương tiện mặc định", "Default vehicle"), listOf(L("Xe máy", "Motorbike"), L("Ô tô", "Car")), nav.mode.ordinal) { i ->
                engine.setDefaultMode(TravelMode.entries[i])
            }
            Switch2(
                L("Dẫn đường bằng giọng nói", "Voice guidance"), !nav.muted,
                L("Đọc ngã rẽ tiếng Việt / Anh qua tai nghe & loa", "Spoken turn alerts over Bluetooth & speaker"),
            ) { on -> if (on == nav.muted) engine.toggleMute() }
            Column {
                Text(L("Báo rẽ bằng thông báo", "Turn alerts as notifications"))
                Text(
                    L("300 m, 60 m trước chỗ rẽ · lệch đường · đến nơi", "300 m, 60 m before turns · off route · arrival"),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch2(
                L("Giả lập chạy tuyến (Test)", "Route Simulator (Test)"), nav.simEnabled,
                L("Hiện nút chạy thử tại bàn", "Show the desk-testing Simulate button"),
            ) { on -> engine.setSimEnabled(on) }
        }

        Section(L("QUYỀN", "PERMISSIONS")) {
            val location = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val notifications = NotificationManagerCompat.from(context).areNotificationsEnabled()
            PermissionRow(L("Vị trí", "Location"), location)
            PermissionRow(L("Thông báo", "Notifications"), notifications)
            Text(
                L("Mở Cài đặt Android", "Open Android Settings"),
                Modifier.fillMaxWidth().clickable {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                },
                color = GoViaColors.Teal, fontWeight = FontWeight.Medium,
            )
            Text(
                L(
                    "Vị trí để tìm đường và báo rẽ khi khoá màn hình. Thông báo để đồng hồ rung báo rẽ.",
                    "Location is used for routing and turn alerts while locked. Notifications let the watch vibrate for turns.",
                ),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Section(L("GIỚI THIỆU", "ABOUT")) {
            val version = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty() }
            Row(Modifier.fillMaxWidth()) {
                Text(L("Phiên bản", "Version"), Modifier.weight(1f))
                Text(version, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            LinkRow(L("Nhóm hỗ trợ Telegram", "Telegram support group"), "https://t.me/goviasupport")
            LinkRow(L("Chính sách quyền riêng tư", "Privacy policy"), PRIVACY_URL)
            Text(
                L("Bản đồ © OpenStreetMap · OpenFreeMap · Tìm đường OSRM", "Map © OpenStreetMap · OpenFreeMap · Routing OSRM"),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LinkRow(label: String, url: String) {
    val context = LocalContext.current
    Text(
        label, Modifier.fillMaxWidth().clickable { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) },
        color = GoViaColors.Teal, fontWeight = FontWeight.Medium,
    )
}

private fun setLanguage(context: Context, code: String) {
    Prefs(context).language = code
    L10n.apply(code)
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}

@Composable
private fun Switch2(label: String, checked: Boolean, detail: String? = null, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label)
            if (detail != null) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun PermissionRow(label: String, granted: Boolean) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, Modifier.weight(1f))
        Text(
            if (granted) L("Đã cho phép", "Allowed") else L("Chưa cho phép", "Not allowed"),
            color = if (granted) GoViaColors.Teal else MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun Choice(label: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEachIndexed { i, text -> FilterChip(selected = i == selected, onClick = { onSelect(i) }, label = { Text(text) }) }
        }
    }
}

/** iOS Settings "GoVia Pro" row: status, price, opens the paywall. */
@Composable
private fun ProRow() {
    val context = LocalContext.current
    val store = remember { ProStore.get(context) }
    val s by store.state.collectAsState()
    val subtitle = when {
        s.isLifetime -> L("Đã mở khóa trọn đời", "Lifetime unlocked")
        s.isTrialActive -> L("Đang dùng thử miễn phí · còn ${s.trialDaysLeft()} ngày", "Free trial · ${s.trialDaysLeft()} day(s) left")
        s.canStartTrial -> L("Dùng thử 7 ngày miễn phí · Trọn đời ${s.priceText}", "7-day free trial · Lifetime ${s.priceText}")
        else -> L("Mở khóa gửi lộ trình lên đồng hồ trọn đời", "Unlock unlimited watch sync for life")
    }
    Card(Modifier.fillMaxWidth().clickable { store.showPaywall() }) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (s.isLifetime) Icons.Filled.Verified else Icons.Filled.WorkspacePremium, null,
                tint = GoViaColors.Teal, modifier = Modifier.padding(end = 14.dp),
            )
            Column(Modifier.weight(1f)) {
                Text("GoVia Pro", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    subtitle, style = MaterialTheme.typography.bodySmall,
                    color = if (s.isLifetime || s.isTrialActive) GoViaColors.Teal else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!s.isLifetime) Text(s.priceText, color = GoViaColors.Teal, fontWeight = FontWeight.SemiBold)
        }
    }
}
