package com.nhavo.govia.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nhavo.govia.android.L
import com.nhavo.govia.android.offline.OfflineMapManager
import com.nhavo.govia.android.offline.OfflineMapManager.Region
import com.nhavo.govia.android.offline.OfflineMapManager.RegionState
import kotlin.math.roundToInt

/** Settings: offline Vietnam routing (port of iOS `OfflineMapSection`). */
@Composable
fun OfflineMapSection() {
    val context = LocalContext.current
    val manager = remember { OfflineMapManager.get(context) }
    val states by manager.states.collectAsState()
    val manifest by manager.manifest.collectAsState()
    val prefer by manager.preferOffline.collectAsState()
    var expanded by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { if (manager.manifest.value == null) manager.fetchCatalog() }
    val installed = Region.entries.count { states[it] is RegionState.Installed }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(L("Tối ưu tìm đường Việt Nam & Offline", "Vietnam & Offline routing"))
                Text(
                    L(
                        "Tối ưu tuyến xe máy tránh cao tốc tại Việt Nam, tìm đường cực nhanh cả khi không có mạng 4G",
                        "Optimized motorbike routing in Vietnam without highways, works fast even offline",
                    ),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = prefer, onCheckedChange = manager::setPreferOffline)
        }
        Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }, verticalAlignment = Alignment.CenterVertically) {
            Text(L("Chọn khu vực tải về (3 miền)", "Download regions (3 areas)"), Modifier.weight(1f), fontWeight = FontWeight.Medium)
            if (installed > 0) Text("$installed/3", color = GoViaColors.Teal, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(end = 6.dp))
            Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null)
        }
        if (expanded) {
            for (region in Region.entries) RegionRow(manager, region, states[region] ?: RegionState.NotInstalled, manifest)
        }
        Text(
            L(
                "Gói dữ liệu được tối ưu riêng cho đường phố & hẻm xe máy tại Việt Nam, hỗ trợ tìm đường ngay cả khi mất sóng 4G. Nếu đi qua vùng chưa tải, app tự động chuyển sang tìm đường trực tuyến.",
                "Optimized for Vietnam streets and motorbike routes, working even without cellular signal. Routes outside downloaded regions automatically use online routing.",
            ),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun RegionRow(manager: OfflineMapManager, region: Region, st: RegionState, manifest: OfflineMapManager.Manifest?) {
    val info = manifest?.regions?.firstOrNull { it.id == region.raw }
    val subtitle = info?.subtitle ?: region.defaultSubtitle
    val small = MaterialTheme.typography.bodySmall
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val tealButton = ButtonDefaults.buttonColors(containerColor = GoViaColors.Teal)
    when (st) {
        RegionState.NotInstalled, is RegionState.Failed -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(region.displayName, fontWeight = FontWeight.SemiBold)
                Text(subtitle, style = small, color = dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (info != null) Text(manager.formatBytes(info.sizeBytes), style = small, color = dim)
                if (st is RegionState.Failed) Text(st.message, style = small, color = MaterialTheme.colorScheme.error)
            }
            Button(onClick = { manager.startDownload(region) }, colors = tealButton) { Text(L("Tải về", "Download")) }
        }
        RegionState.Checking -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(region.displayName, fontWeight = FontWeight.SemiBold)
                Text(L("Đang chuẩn bị tải…", "Preparing download…"), style = small, color = dim)
            }
            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        }
        is RegionState.Downloading -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${region.displayName} · ${(st.progress * 100).roundToInt()}%", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                TextButton(onClick = { manager.cancelDownload(region) }) { Text(L("Hủy", "Cancel")) }
            }
            LinearProgressIndicator(progress = { st.progress.toFloat() }, Modifier.fillMaxWidth(), color = GoViaColors.Teal)
            Text(
                "${manager.formatBytes(st.written)} / ${if (st.total > 0) manager.formatBytes(st.total) else "…"}",
                style = small, color = dim,
            )
        }
        is RegionState.Installed -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.CheckCircle, null, tint = Color(0xFF34C759), modifier = Modifier.padding(end = 8.dp))
            Column(Modifier.weight(1f)) {
                Text(region.displayName, fontWeight = FontWeight.SemiBold)
                Text(
                    L("Đã tải · ${manager.formatBytes(st.sizeBytes)} · ${st.version}", "Downloaded · ${manager.formatBytes(st.sizeBytes)} · ${st.version}"),
                    style = small, color = dim,
                )
            }
            if (manager.hasUpdate(region)) {
                Button(onClick = { manager.startDownload(region) }, colors = tealButton) { Text(L("Cập nhật", "Update")) }
            }
            IconButton(onClick = { manager.deleteRegion(region) }) {
                Icon(Icons.Filled.Delete, L("Xóa ${region.displayName}", "Delete ${region.displayName}"), tint = MaterialTheme.colorScheme.error)
            }
        }
    }
}
