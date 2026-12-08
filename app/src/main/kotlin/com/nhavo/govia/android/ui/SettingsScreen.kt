package com.nhavo.govia.android.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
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
import androidx.compose.material3.Slider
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
import com.nhavo.govia.android.watch.WatchSession
import com.nhavo.govia.core.watchproto.WatchConfig
import kotlin.math.roundToInt

/**
 * Settings tab: language and the watch app settings that travel in `cfg`. The draggable clock / HUD position
 * pickers, the wrist-angle dial and the live watch preview of iOS come later (they need the watch preview renderer).
 */
@Composable
fun SettingsScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val session = remember { WatchSession.get(context) }
    val store = session.settings
    val prefs by store.prefs.collectAsState()
    val c = prefs.config
    fun cfg(change: (WatchConfig) -> WatchConfig) = store.update { it.copy(config = change(it.config)) }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(L("Cài đặt", "Settings"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)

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
            Switch2(L("Chế độ 2.5D", "2.5D mode"), c.gameMode25D) { v -> cfg { it.copy(gameMode25D = v) } }
        }

        Section(L("BẢN ĐỒ TRÊN ĐỒNG HỒ", "WATCH MAP")) {
            Choice(L("Độ xa", "Zoom"), listOf(L("Gần", "Near"), L("Vừa", "Medium"), L("Xa", "Far")), c.zoom) { i -> cfg { it.copy(zoom = i) } }
            Choice(L("Màu bản đồ", "Map theme"), listOf(L("Tối", "Dark"), L("Sáng", "Light")), if (c.theme == "light") 1 else 0) { i ->
                cfg { it.copy(theme = if (i == 1) "light" else "dark") }
            }
            Choice(L("Chi tiết đường", "Road detail"), listOf(L("Nhẹ (Fit 3/4)", "Light"), L("Vừa", "Medium"), L("Đầy đủ (GT)", "Full (GT)")), c.roadDetail.value) { i ->
                cfg { it.copy(roadDetail = WatchConfig.RoadDetail.entries[i]) }
            }
            Choice(L("Mặt đồng hồ", "Watch face"), listOf(L("Vuông", "Square"), L("Tròn", "Round")), c.faceShape.ordinal) { i ->
                cfg { it.copy(faceShape = WatchConfig.FaceShape.entries[i]) }
            }
            Text(L("Góc cổ tay: ${c.wristOffsetDeg}°", "Wrist angle: ${c.wristOffsetDeg}°"))
            Slider(
                value = c.wristOffsetDeg.toFloat(), onValueChange = { v -> cfg { it.copy(wristOffsetDeg = v.roundToInt()) } },
                valueRange = -90f..90f,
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
private fun Switch2(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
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
