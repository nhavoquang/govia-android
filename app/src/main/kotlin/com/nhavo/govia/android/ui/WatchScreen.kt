package com.nhavo.govia.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.nhavo.govia.android.L
import com.nhavo.govia.android.L10n
import com.nhavo.govia.android.nav.NavPhase
import com.nhavo.govia.android.watch.WatchSession
import com.nhavo.govia.core.nav.NavText
import com.nhavo.govia.watch.LinkState

/** Watch tab: connection state, the route being sent, how to connect (port of iOS WatchScreen, without the Huawei-only parts until M5). */
@Composable
fun WatchScreen(openMap: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val session = remember { WatchSession.get(context) }
    val link by session.transport.state.collectAsState()
    val nav by session.engineState().collectAsState()
    val status by session.status.collectAsState()
    val sending by session.isSending.collectAsState()
    val needsSync by session.settings.needsSync.collectAsState()
    val watchRoute by session.watchRoute.collectAsState()
    var showPreview by remember { mutableStateOf(false) }
    val vi = L10n.vietnamese

    val preview = watchRoute
    if (showPreview && preview != null) {
        Dialog(onDismissRequest = { showPreview = false }) {
            GoCard { WatchPreview(preview) }
        }
    }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        GoPageTitle(L("Đồng hồ", "Watch"))

        GoCard(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val connected = link == LinkState.Connected
                Box(
                    Modifier.size(88.dp).clip(CircleShape).background(if (connected) GoViaColors.Teal.copy(alpha = 0.14f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Watch, contentDescription = null, Modifier.size(48.dp), tint = if (connected) GoViaColors.Teal else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(linkTitle(link), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                Text(linkDetail(link), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                if (!com.nhavo.govia.android.watch.WatchTransports.isReal) {
                    Text(
                        L("Bản thử: gói tin chỉ được ghi lại, chưa gửi thật. Kết nối đồng hồ thật cần Wear Engine (sau khi Huawei duyệt).",
                            "Test build: packets are only recorded, not sent. A real watch needs Wear Engine (after Huawei approves the app)."),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                    )
                }
            }
        }

        GoSection(L("LỘ TRÌNH", "ROUTE")) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                val route = nav.route
                if (nav.phase == NavPhase.NAVIGATING && route != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Flag, contentDescription = null, tint = GoViaColors.Teal)
                        Column {
                            Text(nav.destination?.name ?: L("Điểm đã chọn", "Selected place"), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                            Text(
                                NavText.distance(route.distance) + " · " + NavText.duration(route.duration, vi) +
                                    " · " + route.turns.size + L(" chỗ rẽ", " turns"),
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    if (needsSync) Text(L("Cài đặt đồng hồ đã đổi, sẽ gửi cùng lần gửi tới.", "Watch settings changed, they go with the next send."), style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GoPrimaryButton(
                            if (sending) L("Đang gửi...", "Sending...") else L("Gửi lại", "Send again"), onClick = session::resend,
                            modifier = Modifier.weight(1f), enabled = !sending,
                            icon = { Icon(Icons.Filled.Send, contentDescription = null, Modifier.size(18.dp), tint = Color.White) },
                        )
                        GoSoftButton(
                            L("Xem trước", "Preview"), onClick = { showPreview = true }, modifier = Modifier.weight(1f), enabled = watchRoute != null,
                            icon = { Icon(Icons.Filled.Visibility, contentDescription = null, Modifier.size(18.dp)) },
                        )
                    }
                } else {
                    Text(L("Chưa dẫn đường. Chọn điểm đến và bấm Bắt đầu, lộ trình sẽ tự gửi sang đồng hồ.", "Not navigating. Pick a destination and tap Start; the route is sent to the watch automatically."),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    GoPrimaryButton(L("Chọn điểm đến", "Choose a destination"), onClick = openMap, modifier = Modifier.fillMaxWidth())
                }
            }
        }

        val log by session.log.collectAsState()
        if (log.isNotEmpty()) GoSection(L("NHẬT KÝ KẾT NỐI", "CONNECTION LOG")) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                log.take(12).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }

        GoSection(L("CÁCH KẾT NỐI", "HOW TO CONNECT")) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("1. " + L("Ghép đồng hồ với Huawei Health trên điện thoại này.", "Pair the watch in Huawei Health on this phone."))
                Text("2. " + L("Cài GoVia trên đồng hồ từ AppGallery trong Huawei Health.", "Install GoVia on the watch from AppGallery in Huawei Health."))
                Text("3. " + L("Mở GoVia trên đồng hồ, rồi bắt đầu dẫn đường ở đây.", "Open GoVia on the watch, then start navigating here."))
            }
        }
        Spacer(Modifier.navigationBarsPadding().height(TabBarClearance))
    }
}

private fun linkTitle(s: LinkState): String = when (s) {
    LinkState.Connected -> L("Đã kết nối", "Connected")
    LinkState.NoHealth -> L("Chưa có Huawei Health", "HUAWEI Health is missing")
    LinkState.NoDevice -> L("Chưa có đồng hồ", "No watch yet")
    LinkState.NeedAuth -> L("Cần cấp quyền", "Authorization needed")
    is LinkState.Error -> L("Lỗi kết nối", "Connection error")
}

private fun linkDetail(s: LinkState): String = when (s) {
    LinkState.Connected -> L("Sẵn sàng gửi lộ trình.", "Ready to send routes.")
    LinkState.NoHealth -> L("Cài Huawei Health từ AppGallery và để nó chạy nền.", "Install HUAWEI Health from AppGallery and let it run in the background.")
    LinkState.NoDevice -> L("Ghép đồng hồ trong Huawei Health.", "Pair the watch in HUAWEI Health.")
    LinkState.NeedAuth -> L("Cho phép GoVia trong Huawei Health.", "Allow GoVia in HUAWEI Health.")
    is LinkState.Error -> "(${s.code}) ${s.message}"
}
