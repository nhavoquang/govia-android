package com.nhavo.govia.android.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.shape.RoundedCornerShape
import com.nhavo.govia.android.notify.AnnouncementManager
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

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        GoPageTitle(L("Cài đặt", "Settings"))

        ProRow()

        // Grouped by what it changes; each area has its own coloured badge (easier to find than one long list).
        GoSection(L("Hiển thị trên đồng hồ", "Watch display"), icon = Icons.Filled.Watch, tint = GoViaColors.Teal) {
            val modes = c.availableModes
            fun modeLabel(m: WatchConfig.ViewMode) = when (m) {
                WatchConfig.ViewMode.VECTOR_2D -> "2D Vector"
                WatchConfig.ViewMode.COCKPIT_25D -> "2.5D"
                WatchConfig.ViewMode.TEXT_ONLY -> L("Chữ", "Text")
                WatchConfig.ViewMode.BIG_PICTURE -> "2D HD"
            }
            GoChoice(L("Chế độ trên đồng hồ", "Watch display"), modes.map(::modeLabel), modes.indexOf(c.viewMode).coerceAtLeast(0)) { i ->
                cfg { it.copy(viewMode = modes[i]) }
            }
            if (c.viewMode == WatchConfig.ViewMode.BIG_PICTURE) {
                val styles = WatchConfig.HdMapStyle.entries
                val names = listOf(L("Tối đơn giản", "Simple Dark"), L("Hiện đại tối", "Modern Dark"), L("Hiện đại sáng", "Modern Light"),
                    L("Sáng đơn giản", "Simple Light"), L("Vệ tinh", "Satellite"))
                GoChoice(L("Kiểu bản đồ 2D HD", "2D HD map style"), names, styles.indexOf(c.hdStyle)) { i -> cfg { it.copy(hdStyle = styles[i]) } }
            }
            if (c.viewMode == WatchConfig.ViewMode.VECTOR_2D) {
                GoChoice(L("Tốc độ vẽ 2D", "2D frame rate"), listOf(L("Tự động", "Auto"), "10 FPS", "3-4 FPS"), c.vecDt) { i -> cfg { it.copy(vecDt = i) } }
            }
            // Text mode draws no map: its map options are hidden.
            if (!c.textOnly) {
            GoChoice(L("Độ xa", "Zoom"), listOf(L("Gần", "Near"), L("Vừa", "Medium"), L("Xa", "Far")), c.zoom) { i -> cfg { it.copy(zoom = i) } }
            GoChoice(L("Màu bản đồ", "Map theme"), listOf(L("Tối", "Dark"), L("Sáng", "Light")), if (c.theme == "light") 1 else 0) { i ->
                cfg { it.copy(theme = if (i == 1) "light" else "dark") }
            }
            GoChoice(L("Chi tiết đường", "Road detail"), listOf(L("Nhẹ (Fit 3/4)", "Light"), L("Vừa", "Medium"), L("Đầy đủ (GT)", "Full (GT)")), c.roadDetail.value) { i ->
                cfg { it.copy(roadDetail = WatchConfig.RoadDetail.entries[i]) }
            }
            if (!c.textOnly) Text(
                L("Áp dụng cho 2D Vector và 2D HD.", "Applies to 2D Vector and 2D HD."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (c.roadDetail == WatchConfig.RoadDetail.FULL) {
                GoSwitchRow(L("Khối nhà phẳng 2D (GT)", "2D building blocks (GT)"), c.showBlocks, detail = L("Chỉ áp dụng cho 2D Vector", "2D Vector only")) { v -> cfg { it.copy(showBlocks = v) } }
                GoSwitchRow(L("Cảnh báo camera / đèn đỏ (GT)", "Camera / signal alerts (GT)"), c.showAlerts) { v -> cfg { it.copy(showAlerts = v) } }
            }
            }
        }

        GoSection(L("Thông tin & hành vi đồng hồ", "Watch info & behaviour"), icon = Icons.Filled.Tune, tint = Color(0xFF007AFF)) {
            GoSwitchRow(L("Tự bắt đầu khi nhận lộ trình", "Start automatically on a route"), c.autoStart) { v -> cfg { it.copy(autoStart = v) } }
            GoSwitchRow(L("Rung khi tới chỗ rẽ", "Vibrate at turns"), c.vibrate) { v -> cfg { it.copy(vibrate = v) } }
            GoSwitchRow(L("Giữ sáng màn hình", "Keep the screen on"), c.keepScreenOn) { v -> cfg { it.copy(keepScreenOn = v) } }
            GoSwitchRow(L("Hiện giờ", "Show the time"), c.showClock) { v -> cfg { it.copy(showClock = v) } }
            GoSwitchRow(L("Hiện tên đường", "Show street names"), prefs.showStreetNames, detail = L("Chỉ áp dụng cho 2D Vector", "2D Vector only")) { v -> store.update { it.copy(showStreetNames = v) } }
            GoSwitchRow(L("Hiện giới hạn tốc độ", "Show the speed limit"), prefs.showSpeedLimit) { v -> store.update { it.copy(showSpeedLimit = v) } }
        }

        GoSection(L("Bố cục màn hình đồng hồ", "Watch layout"), icon = Icons.Filled.Dashboard, tint = Color(0xFFAF52DE)) {
            HudLayoutPicker(store, prefs.showSpeedLimit)
            WristAnglePicker(store)
        }

        GoSection(L("Chỉ đường", "Navigation"), icon = Icons.Filled.Navigation, tint = Color(0xFF34C759)) {
            val nav by engine.state.collectAsState()
            GoChoice(L("Phương tiện mặc định", "Default vehicle"), listOf(L("Xe máy", "Motorbike"), L("Ô tô", "Car")), nav.mode.ordinal) { i ->
                engine.setDefaultMode(TravelMode.entries[i])
            }
            GoSwitchRow(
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
            // iOS: turning the simulator on asks for the test-mode password; turning it off does not.
            var askPass by remember { mutableStateOf(false) }
            GoSwitchRow(
                L("Giả lập chạy tuyến (Test)", "Route Simulator (Test)"), nav.simEnabled,
                L("Hiện nút chạy thử tại bàn", "Show the desk-testing Simulate button"),
            ) { on -> if (on) askPass = true else engine.setSimEnabled(false) }
            if (askPass) SimPasswordDialog(onDone = { ok -> askPass = false; if (ok) engine.setSimEnabled(true) })
        }

        GoSection(L("Bản đồ Việt Nam ngoại tuyến", "Offline Vietnam maps"), icon = Icons.Filled.CloudDownload, tint = Color(0xFFFF9500)) {
            OfflineMapSection()
        }

        GoSection(L("Ngôn ngữ", "Language"), icon = Icons.Filled.Language, tint = Color(0xFF5856D6)) {
            GoSegmented(listOf("Tiếng Việt", "English"), if (L10n.vietnamese) 0 else 1, { i ->
                setLanguage(context, if (i == 0) "vi" else "en"); store.markNeedsSync(); session.syncSettingsNow()
            })
        }

        GoSection(L("Quyền & Thông báo", "Permissions & Notifications"), icon = Icons.Filled.Lock, tint = Color(0xFFFF3B30)) {
            val location = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val notifications = NotificationManagerCompat.from(context).areNotificationsEnabled()
            val ann by AnnouncementManager.state.collectAsState()
            val notifPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                AnnouncementManager.setEnabled(context, granted || NotificationManagerCompat.from(context).areNotificationsEnabled())
            }
            GoSwitchRow(
                L("Thông báo cập nhật GoVia", "GoVia update announcements"),
                ann.enabled,
                L("Nhận tin tính năng mới & hướng dẫn (tối đa vài tin/tháng)", "Receive feature updates & tips (a few per month)"),
            ) { on ->
                if (on && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    AnnouncementManager.setEnabled(context, on)
                }
            }
            PermissionRow(L("Vị trí", "Location"), location)
            PermissionRow(L("Thông báo", "Notifications"), notifications)
            GoLinkRow(L("Mở Cài đặt Android", "Open Android Settings")) {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
            Text(
                L(
                    "Vị trí để tìm đường và báo rẽ khi khoá màn hình. Thông báo để đồng hồ rung báo rẽ và nhận tin cập nhật từ GoVia.",
                    "Location is used for routing and turn alerts while locked. Notifications let the watch vibrate for turns and show GoVia updates.",
                ),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        GoSection(L("Giới thiệu", "About"), icon = Icons.Filled.Info, tint = Color(0xFF8E8E93)) {
            val version = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty() }
            // iOS: tapping the version 3 times opens the connection log (for finding out why the watch does not answer).
            var showLog by remember { mutableStateOf(false) }
            var taps by remember { mutableStateOf(0) }
            var lastTap by remember { mutableStateOf(0L) }
            Box(Modifier.fillMaxWidth().clickable {
                val now = System.currentTimeMillis()
                taps = if (now - lastTap > 1_200) 1 else taps + 1
                lastTap = now
                if (taps >= 3) { taps = 0; showLog = true }
            }) { GoValueRow(L("Phiên bản", "Version"), version) }
            if (showLog) ConnectionLogDialog(session, onClose = { showLog = false })
            LinkRow(L("Nhóm hỗ trợ Telegram", "Telegram support group"), "https://t.me/goviasupport")
            LinkRow(L("Chính sách quyền riêng tư", "Privacy policy"), PRIVACY_URL)
            Text(
                L("Bản đồ © OpenStreetMap · OpenFreeMap · Tìm đường OSRM, Valhalla · Địa điểm © Overture Maps (Meta, Microsoft, Foursquare)", "Map © OpenStreetMap · OpenFreeMap · Routing OSRM, Valhalla · Places © Overture Maps (Meta, Microsoft, Foursquare)"),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.navigationBarsPadding().height(TabBarClearance))
    }
}

/** iOS `WatchLogScreen`: the app's watch messages and the Wear Engine steps, with a Copy button. */
@Composable
private fun ConnectionLogDialog(session: WatchSession, onClose: () -> Unit) {
    val context = LocalContext.current
    val appLog by session.log.collectAsState()
    val wearLog by session.transport.log.collectAsState()
    // Newest first: the app's lines carry their time; the Wear Engine steps come after, newest first too.
    // Details (app signature, Huawei apps, SDK errors and log lines) are read once when the log opens, off the main thread.
    var details by remember { mutableStateOf<List<String>>(emptyList()) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        details = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { session.transport.details() }.getOrDefault(emptyList()) }
    }
    val text = (appLog + wearLog.asReversed().map { "Wear Engine: $it" } +
        (if (details.isEmpty()) emptyList() else listOf("", "--- Chi tiết ---") + details) +
        // Last shared Google Maps link: each request and its answer, to see why a link found no place.
        com.nhavo.govia.core.search.SharedLink.lastTrace.let { if (it.isEmpty()) emptyList() else listOf("", "--- Link chia sẻ gần nhất ---") + it }
        ).joinToString("\n")
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(L("Log kết nối", "Connection log"), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(enabled = text.isNotEmpty(), onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("GoVia log", text))
                        android.widget.Toast.makeText(context, L("Đã chép", "Copied"), android.widget.Toast.LENGTH_SHORT).show()
                    }) { Text(L("Sao chép", "Copy")) }
                    TextButton(onClick = onClose) { Text(L("Đóng", "Close")) }
                }
                AnnouncementDiagnosticsCard()
                Text(
                    text.ifEmpty { L("Chưa có log nào.", "No log entries yet.") },
                    Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                )
            }
        }
    }
}

@Composable
private fun AnnouncementDiagnosticsCard() {
    val context = LocalContext.current
    val ann by AnnouncementManager.state.collectAsState()
    val lastCheckText = remember(ann.lastCheckMs) {
        if (ann.lastCheckMs <= 0L) L("Chưa kiểm tra", "Never")
        else java.text.SimpleDateFormat("HH:mm:ss dd/MM", java.util.Locale.getDefault())
            .format(java.util.Date(ann.lastCheckMs))
    }
    GoCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.Campaign, null, tint = GoViaColors.Teal, modifier = Modifier.size(20.dp))
                Text(
                    L("Chẩn đoán Thông báo (GitHub JSON)", "Announcement Diagnostics (GitHub JSON)"),
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
                )
            }
            Text(
                "Feed: ${AnnouncementManager.FEED_URL.removePrefix("https://")}",
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "Channel: ${if (ann.betaChannel) "all + beta" else "all"} · Last: $lastCheckText",
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val statusColor = when {
                ann.status.startsWith("notified") || ann.status.startsWith("ok") || ann.status == "local-test-sent" -> GoViaColors.Teal
                ann.status == "disabled" || ann.status == "idle" || ann.status == "seen-cleared" -> MaterialTheme.colorScheme.onSurfaceVariant
                else -> GoViaColors.Warn
            }
            Text(
                "Status: ${if (ann.isChecking) "checking..." else ann.status}",
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontWeight = FontWeight.SemiBold),
                color = statusColor,
            )
            GoSwitchRow(
                L("Nhận kênh Beta (test)", "Receive Beta channel (test)"),
                ann.betaChannel,
            ) { AnnouncementManager.setBetaChannel(context, it) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = !ann.isChecking,
                    onClick = { AnnouncementManager.checkInBackground(context, force = true) },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = GoViaColors.Teal, contentColor = Color.White),
                ) { Text(L("Kiểm tra ngay", "Check now")) }
                OutlinedButton(
                    onClick = { AnnouncementManager.sendLocalTestNotification(context) },
                    shape = CircleShape,
                ) { Text(L("Test banner", "Test banner")) }
            }
            TextButton(onClick = { AnnouncementManager.clearSeenHistory(context) }) {
                Text(L("Xoá lịch sử tin đã xem (test lại)", "Reset seen IDs (re-test)"))
            }
        }
    }
}

/** iOS SettingsScreen "Test mode password" alert. */
@Composable
private fun SimPasswordDialog(onDone: (Boolean) -> Unit) {
    var input by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { onDone(false) },
        title = { Text(L("Mật khẩu chế độ Test", "Test mode password")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    if (wrong) L("Mật khẩu không đúng. Vui lòng thử lại.", "Incorrect password. Please try again.")
                    else L("Nhập mật khẩu để bật chế độ giả lập chạy tuyến.", "Enter the password to enable Route Simulator."),
                )
                OutlinedTextField(
                    value = input, onValueChange = { input = it }, singleLine = true,
                    placeholder = { Text(L("Nhập mật khẩu", "Enter password")) },
                    visualTransformation = PasswordVisualTransformation(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (input.trim() == SIM_PASSWORD) onDone(true) else { wrong = true; input = "" }
            }) { Text(L("Xác nhận", "Confirm")) }
        },
        dismissButton = { TextButton(onClick = { onDone(false) }) { Text(L("Hủy", "Cancel")) } },
    )
}

private const val SIM_PASSWORD = "govia2026"

@Composable
private fun LinkRow(label: String, url: String) {
    val context = LocalContext.current
    GoLinkRow(label) { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}

private fun setLanguage(context: Context, code: String) {
    Prefs(context).language = code
    L10n.apply(code)
}

@Composable
private fun PermissionRow(label: String, granted: Boolean) {
    GoValueRow(
        label, if (granted) L("Đã cho phép", "Allowed") else L("Chưa cho phép", "Not allowed"),
        if (granted) GoViaColors.Teal else MaterialTheme.colorScheme.error,
    )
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
    val active = s.isLifetime || s.isTrialActive
    GoCard(Modifier.fillMaxWidth(), onClick = { store.showPaywall() }) {
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(
                Modifier.size(48.dp).clip(CircleShape).background(GoViaColors.Gradient),
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (s.isLifetime) Icons.Filled.Verified else Icons.Filled.WorkspacePremium, null, Modifier.size(26.dp), tint = Color.White)
            }
            Column(Modifier.weight(1f)) {
                Text("GoVia Pro", style = MaterialTheme.typography.titleMedium)
                Text(
                    subtitle, style = MaterialTheme.typography.bodySmall,
                    color = if (active) GoViaColors.Teal else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!s.isLifetime) Text(
                s.priceText, color = GoViaColors.Teal, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
                style = MaterialTheme.typography.titleMedium,
            )
        }
    }
}
