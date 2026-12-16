package com.nhavo.govia.android.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nhavo.govia.android.L
import com.nhavo.govia.android.pro.ProStore

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** GoVia Pro paywall (port of iOS `ProPaywallView`): 7-day free trial, one-time lifetime purchase via Google Play. */
@Composable
fun PaywallScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val store = remember { ProStore.get(context) }
    val s by store.state.collectAsState()
    var showTerms by remember { mutableStateOf(false) }
    val teal = GoViaColors.Teal
    fun close() { store.showPaywall(false); onClose() }

    Column(Modifier.fillMaxSize().background(Color.Black)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            Box(Modifier.weight(1f))
            TextButton(onClick = ::close) { Text(L("Để sau", "Later"), color = Color.Gray) }
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            Box(
                Modifier.size(76.dp).background(Brush.linearGradient(listOf(teal, GoViaColors.Deep)), RoundedCornerShape(20.dp)),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Navigation, null, tint = Color.White, modifier = Modifier.size(40.dp)) }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("GoVia Pro", color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Bold)
                Text(
                    L("Dùng thử miễn phí 7 ngày, sau đó mua một lần dùng trọn đời.", "Try it free for 7 days, then buy once to keep it for good."),
                    color = Color.Gray, textAlign = TextAlign.Center,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Feature(Icons.Filled.Navigation, L("Dẫn đường xe máy tránh cao tốc & bản đồ Offline 3 miền", "Motorbike navigation avoiding expressways & 3-region offline maps"))
                Feature(Icons.Filled.Watch, L("Chỉ đường 2D & 2.5D trực tiếp trên đồng hồ Huawei", "2D & 2.5D turn-by-turn directions right on your Huawei watch"))
                Feature(Icons.Filled.Star, L("Lưu địa điểm yêu thích & chọn điểm đến trên bản đồ", "Save favourite places and pick destinations on the map"))
                Feature(Icons.Filled.Block, L("Không quảng cáo, không tài khoản, không theo dõi", "No ads, no account, no tracking"))
            }
        }

        Column(
            Modifier.fillMaxWidth().background(Color(0xFF141414)).padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (s.isLifetime) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Verified, null, tint = teal)
                    Text("  " + L("Bạn đã sở hữu GoVia Pro trọn đời", "You already own GoVia Pro Lifetime"), color = teal, fontWeight = FontWeight.SemiBold)
                }
            } else {
                if (s.canStartTrial) {
                    GoPrimaryButton(
                        L("Dùng thử miễn phí 7 ngày", "Try Free for 7 Days"),
                        onClick = { store.startFreeTrial(); close() }, enabled = !s.isPurchasing, modifier = Modifier.fillMaxWidth(),
                    )
                }
                val buyText = L("Mua trọn đời · ${s.priceText}", "Buy Once · ${s.priceText}")
                val buy = { context.findActivity()?.let(store::purchaseLifetime); Unit }
                if (s.canStartTrial) {
                    GoSoftButton(buyText, onClick = buy, enabled = !s.isPurchasing, modifier = Modifier.fillMaxWidth(), tint = teal)
                } else {
                    GoPrimaryButton(buyText, onClick = buy, enabled = !s.isPurchasing, modifier = Modifier.fillMaxWidth())
                }
            }
            Text(
                L("Thanh toán một lần qua Google Play, không tự động gia hạn.", "One payment through Google Play, with no renewal."),
                color = Color.Gray, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
            )
            val orange = Color(0xFFFF9500)
            when {
                s.statusMessage != null -> Text(s.statusMessage!!, color = orange, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                s.clockTampered -> Text(
                    L("Đồng hồ thiết bị bị chỉnh lùi. Vui lòng bật ngày giờ tự động để tiếp tục.", "Device clock was rolled back. Turn on automatic date & time to continue."),
                    color = orange, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
                )
                s.isTrialActive -> Text(
                    L("Đang dùng thử miễn phí · còn ${s.trialDaysLeft()} ngày.", "Free trial active · ${s.trialDaysLeft()} day(s) left."),
                    color = teal, style = MaterialTheme.typography.bodySmall,
                )
                !s.isLifetime && s.trialStartMs != null -> Text(
                    L("Đã hết 7 ngày dùng thử miễn phí.", "Your 7-day free trial has ended."), color = Color.Gray, style = MaterialTheme.typography.bodySmall,
                )
            }
            // Three links on one line: tight padding, one line each (a narrow phone broke "Bảo mật" letter by letter).
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                val pad = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp)
                TextButton(onClick = store::restorePurchases, contentPadding = pad) {
                    Text(L("Khôi phục mua hàng", "Restore Purchases"), color = teal, fontSize = 13.sp, maxLines = 1, softWrap = false)
                }
                TextButton(onClick = { showTerms = true }, contentPadding = pad) {
                    Text(L("Điều khoản", "Terms"), color = teal, fontSize = 13.sp, maxLines = 1, softWrap = false)
                }
                TextButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PRIVACY_URL))) }, contentPadding = pad) {
                    Text(L("Bảo mật", "Privacy"), color = teal, fontSize = 13.sp, maxLines = 1, softWrap = false)
                }
            }
        }
    }
    // Bought (or restored) while the paywall is open: close it, like iOS.
    LaunchedEffect(s.isLifetime) { if (s.isLifetime && s.showPaywall) close() }

    if (showTerms) AlertDialog(
        onDismissRequest = { showTerms = false },
        confirmButton = { TextButton(onClick = { showTerms = false }) { Text("OK") } },
        title = { Text(L("Điều khoản sử dụng", "Terms of Use")) },
        text = {
            Text(
                L(
                    "1. An toàn giao thông: Luôn quan sát đường thực tế và tuân thủ biển báo giao thông. Không thao tác điện thoại khi đang điều khiển phương tiện.\n\n" +
                        "2. Gói GoVia Pro (Trọn đời): Thanh toán một lần duy nhất qua Google Play, không tự động gia hạn. Bạn có thể khôi phục giao dịch trên các thiết bị Android dùng cùng tài khoản Google.\n\n" +
                        "3. Dùng thử miễn phí 7 ngày: Áp dụng một lần cho mỗi thiết bị để trải nghiệm tính năng gửi dẫn đường sang đồng hồ Huawei.",
                    "1. Road safety: Always watch the real road and obey traffic signs. Do not handle your phone while riding or driving.\n\n" +
                        "2. GoVia Pro (Lifetime): One payment through Google Play, with no renewal. You can restore it on Android devices signed in to the same Google account.\n\n" +
                        "3. 7-day free trial: Once per device, to try sending navigation to your Huawei watch.",
                ),
            )
        },
    )
}

@Composable
private fun Feature(icon: ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = GoViaColors.Teal, modifier = Modifier.size(26.dp))
        Text(text, color = Color.White, modifier = Modifier.padding(start = 14.dp))
    }
}
