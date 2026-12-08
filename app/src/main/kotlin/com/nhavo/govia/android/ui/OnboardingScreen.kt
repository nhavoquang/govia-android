package com.nhavo.govia.android.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nhavo.govia.android.L

const val PRIVACY_URL = "https://govia-web.vercel.app/privacy"

/** First launch: privacy summary (must be accepted), then the watch choice (iOS OnboardingFlowView without the paywall). */
@Composable
fun OnboardingScreen(onFinish: () -> Unit) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    var accepted by rememberSaveable { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Spacer(Modifier.height(24.dp))
                if (step == 0) PrivacyStep(accepted) { accepted = it } else WatchStep()
            }
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { if (step == 0) step = 1 else onFinish() },
                    enabled = step == 1 || accepted,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(L("Tiếp tục", "Continue")) }
            }
        }
    }
}

@Composable
private fun PrivacyStep(accepted: Boolean, onChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    Text(L("Quyền riêng tư", "Privacy"), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
    Text(
        L("GoVia chỉ dùng đúng dữ liệu cần thiết để dẫn đường cho bạn. Đây là bản tóm tắt; chi tiết nằm trong chính sách đầy đủ.",
            "GoVia uses only the data it needs to guide you. This is a summary; the full policy has the details."),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row2(L("Vị trí của bạn", "Your location"),
        L("Dùng khi mở ứng dụng và trong suốt chuyến đi bạn bắt đầu (kể cả khi tắt màn hình) để hiển thị bản đồ, tìm đường và chỉ dẫn rẽ. Ứng dụng không xin quyền vị trí \"Luôn luôn\".",
            "Used while the app is open and during a trip you start (also with the screen off) to show the map, plan routes and give directions. The app never asks for \"Always\" location access."))
    Row2(L("Tìm kiếm & dẫn đường", "Search and routing"),
        L("Địa điểm bạn tìm và điểm đi/đến được gửi tới các dịch vụ bản đồ mở (Photon, OSRM, OpenFreeMap, OpenStreetMap) để trả về địa điểm, lộ trình và bản đồ.",
            "The places you search for and your start/end points are sent to open map services (Photon, OSRM, OpenFreeMap, OpenStreetMap) to get places, routes and map data."))
    Row2(L("Đồng hồ Huawei", "Huawei Watch"),
        L("Chỉ dẫn rẽ và bản đồ được truyền trực tiếp từ điện thoại sang đồng hồ qua Bluetooth và Huawei Health, không đi qua máy chủ của GoVia.",
            "Directions and the map go directly to your watch over Bluetooth and Huawei Health, never through GoVia servers."))
    Row2(L("Không quảng cáo, không bán dữ liệu", "No ads, no selling data"),
        L("Không quảng cáo, không cần tạo tài khoản, không theo dõi và không chia sẻ dữ liệu cá nhân của bạn.",
            "No ads, no account required, no tracking and no selling of your data."))
    TextButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PRIVACY_URL))) }) {
        Text(L("Đọc chính sách bảo mật đầy đủ", "Read the full privacy policy"))
    }
    Row(Modifier.fillMaxWidth().clickable { onChange(!accepted) }, verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = accepted, onCheckedChange = onChange)
        Text(L("Tôi đã đọc và đồng ý với chính sách bảo mật", "I have read and agree to the privacy policy"))
    }
}

@Composable
private fun Row2(title: String, body: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun WatchStep() {
    var huawei by rememberSaveable { mutableStateOf(true) }
    Text(L("Đồng hồ của bạn", "Your watch"), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
    Text(
        L("Chọn thiết bị bạn đang dùng để GoVia hướng dẫn kết nối.", "Choose the device you use so GoVia can guide you through connecting it."),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(8.dp)) {
            Row(Modifier.fillMaxWidth().clickable { huawei = true }, verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = huawei, onClick = { huawei = true })
                Column {
                    Text("Huawei Watch", fontWeight = FontWeight.SemiBold)
                    Text(L("WATCH FIT 3, FIT 4, WATCH GT 4, GT 5 trở lên. Kết nối qua ứng dụng Huawei Health.",
                        "WATCH FIT 3, FIT 4, WATCH GT 4, GT 5 and later. Connects through the Huawei Health app."),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(Modifier.fillMaxWidth().clickable { huawei = false }, verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = !huawei, onClick = { huawei = false })
                Column {
                    Text(L("Dùng trên điện thoại trước", "Use on the phone first"), fontWeight = FontWeight.SemiBold)
                    Text(L("Dẫn đường trên điện thoại, có thể kết nối đồng hồ Huawei bất cứ lúc nào.",
                        "Navigate on the phone now and connect a Huawei watch any time."),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    if (huawei) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(L("Mẹo kết nối lần đầu", "Quick first-time connect tips"), fontWeight = FontWeight.SemiBold)
                Text("1. " + L("Cài GoVia trên đồng hồ qua AppGallery trong ứng dụng Huawei Health.", "Install GoVia on the watch via AppGallery inside the Huawei Health app."))
                Text("2. " + L("Mở sẵn Huawei Health chạy nền (thấy đồng hồ đã kết nối) trước khi bấm Kết nối trong GoVia.", "Open Huawei Health first and keep it running in the background before tapping Connect in GoVia."))
                Text("3. " + L("Nếu lần đầu thấy màn hình đen hoặc chưa hiện trang cấp quyền, quay lại GoVia bấm Kết nối thêm 1–2 lần.", "If it opens to a blank screen the first time, return to GoVia and tap Connect 1–2 more times."))
            }
        }
    }
    Text(L("Bạn có thể thay đổi bất cứ lúc nào trong tab Đồng hồ.", "You can change this any time in the Watch tab."),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
