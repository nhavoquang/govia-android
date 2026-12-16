package com.nhavo.govia.android.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.nhavo.govia.android.L
import com.nhavo.govia.android.L10n
import com.nhavo.govia.android.offline.OfflineMapManager
import com.nhavo.govia.android.offline.OfflineMapManager.Region
import com.nhavo.govia.android.offline.OfflineMapManager.RegionState
import com.nhavo.govia.android.offline.OfflinePackManager
import com.nhavo.govia.android.offline.OfflinePackManager.State
import com.nhavo.govia.core.model.LatLon
import com.nhavo.govia.core.routing.packs.PackCatalog
import com.nhavo.govia.core.routing.packs.Province
import com.nhavo.govia.core.routing.packs.VietnamProvinces
import kotlinx.coroutines.launch

/** Settings: the offline switch, and the way to the list of provinces (port of iOS `OfflineMapSection`). */
@Composable
fun OfflineMapSection() {
    val context = LocalContext.current
    val regions = remember { OfflineMapManager.get(context) }
    val packs = remember { OfflinePackManager.get(context) }
    val regionStates by regions.states.collectAsState()
    val packStates by packs.states.collectAsState()
    val prefer by regions.preferOffline.collectAsState()
    var open by rememberSaveable { mutableStateOf(false) }

    // Read again when a download ends (packStates changes).
    val installed = remember(packStates) { packs.installedCount }
    val hasRegionMap = Region.entries.any { regionStates[it] is RegionState.Installed || regions.isInstalledOnDisk(it) }
    val status = when {
        installed > 0 -> L("$installed tỉnh", "$installed provinces")
        hasRegionMap -> L("Gói cũ", "Earlier map")
        else -> null
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        GoSwitchRow(
            L("Tối ưu tìm đường Việt Nam & Offline", "Vietnam & Offline routing"), prefer,
            L(
                "Tối ưu tuyến xe máy tránh cao tốc tại Việt Nam, tìm đường cực nhanh cả khi không có mạng 4G",
                "Optimized motorbike routing in Vietnam without highways, works fast even offline",
            ),
            regions::setPreferOffline,
        )
        Row(Modifier.fillMaxWidth().clickable { open = true }, verticalAlignment = Alignment.CenterVertically) {
            Text(L("Tải bản đồ theo tỉnh, thành phố", "Download maps by province"), Modifier.weight(1f), fontWeight = FontWeight.Medium)
            if (status != null) Pill(status)
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(
            L(
                "Gói dữ liệu được tối ưu riêng cho đường phố & hẻm xe máy tại Việt Nam, hỗ trợ tìm đường ngay cả khi mất sóng 4G. Nếu đi qua vùng chưa tải, app tự động chuyển sang tìm đường trực tuyến.",
                "Optimized for Vietnam streets and motorbike routes, working even without cellular signal. Routes outside downloaded regions automatically use online routing.",
            ),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (open) {
        Dialog(onDismissRequest = { open = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            OfflineMapScreen(regions, packs, onClose = { open = false })
        }
    }
}

@Composable
private fun Pill(text: String) {
    Text(
        text, Modifier.padding(end = 6.dp).clip(CircleShape).background(GoViaColors.Teal.copy(alpha = 0.15f)).padding(horizontal = 10.dp, vertical = 3.dp),
        color = GoViaColors.Teal, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
    )
}

/** Where the phone last was, without waiting for a new fix; null without the location permission. */
@SuppressLint("MissingPermission")
private fun lastLocation(context: Context): LatLon? {
    if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED
    ) return null
    val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
    val best = runCatching { lm.getProviders(true).mapNotNull { lm.getLastKnownLocation(it) }.maxByOrNull { it.time } }.getOrNull()
    return best?.let { LatLon(it.latitude, it.longitude) }
}

/** The offline packs: main roads, then the 34 provinces and cities under their three regions (iOS `OfflineMapScreen`). */
@Composable
private fun OfflineMapScreen(regions: OfflineMapManager, packs: OfflinePackManager, onClose: () -> Unit) {
    val context = LocalContext.current
    val states by packs.states.collectAsState()
    val catalog by packs.catalog.collectAsState()
    val catalogError by packs.catalogError.collectAsState()
    val bytesOnDisk by packs.bytesOnDisk.collectAsState()
    val regionStates by regions.states.collectAsState()
    val regionManifest by regions.manifest.collectAsState()
    val here = remember { lastLocation(context)?.let { VietnamProvinces.provinceAt(it) } }
    var open by rememberSaveable { mutableStateOf(setOfNotNull(here?.region)) }
    var search by rememberSaveable { mutableStateOf("") }
    var deleting by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        packs.fetchCatalog()
        if (Region.entries.any { regions.isInstalledOnDisk(it) } && regions.manifest.value == null) regions.fetchCatalog()
    }

    // Everything that reads the store again when a download or a delete ends.
    val rows = RowContext(packs, states, catalog) { deleting = it }

    GoViaPageBackground {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, L("Quay lại", "Back")) }
                Text(L("Bản đồ ngoại tuyến", "Offline maps"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            }
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                OutlinedTextField(
                    search, { search = it }, Modifier.fillMaxWidth(), singleLine = true,
                    placeholder = { Text(L("Tìm tỉnh, cả tên cũ", "Find a province, old names too")) },
                    leadingIcon = { Icon(Icons.Filled.Search, null) }, shape = RoundedCornerShape(16.dp),
                )
                if (search.isEmpty()) {
                    val update = remember(states, catalog) { packs.update }
                    if (update != null) {
                        GoCard(Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(L("Có bản đồ mới", "New maps available"), fontWeight = FontWeight.SemiBold)
                                    Small(L("${update.packs.size} gói · tải ${packs.formatBytes(update.bytes)}", "${update.packs.size} packs · ${packs.formatBytes(update.bytes)} to download"))
                                }
                                TealButton(L("Cập nhật", "Update")) { packs.updateAll() }
                            }
                        }
                    } else if (catalog == null && catalogError != null) {
                        GoCard(Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Small(catalogError!!, Modifier.weight(1f))
                                val scope = androidx.compose.runtime.rememberCoroutineScope()
                                TealButton(L("Thử lại", "Retry")) { scope.launch { packs.fetchCatalog() } }
                            }
                        }
                    }
                    if (here != null) {
                        GoSection(L("Nơi bạn đang ở", "Where you are")) { rows.ProvinceRow(here) }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        GoSection(L("Đi xa", "Long trips")) {
                            rows.PackRow(
                                PackCatalog.MAIN_ROADS_ID, OfflinePackManager.name(PackCatalog.MAIN_ROADS_ID),
                                L("Quốc lộ, tỉnh lộ và đường lớn", "National, provincial and larger roads"),
                            )
                        }
                        Footer(L(
                            "Nên tải nếu bạn hay đi xa: có gói này và tỉnh ở hai đầu là tìm được đường khi mất mạng, không cần tải các tỉnh ở giữa.",
                            "For long trips: with this and the provinces at both ends, routes work without a connection, also through provinces you did not download.",
                        ))
                    }
                }
                for (region in VietnamProvinces.regions) {
                    val all = VietnamProvinces.all.filter { it.region == region.id }
                    val shown = all.filter { it.matches(search) }
                    if (shown.isEmpty()) continue
                    val isOpen = search.isNotEmpty() || region.id in open
                    if (search.isNotEmpty()) {
                        GoSection(region.displayName(L10n.vietnamese)) { for (p in shown) rows.ProvinceRow(p) }
                    } else {
                        GoCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                Row(
                                    Modifier.fillMaxWidth().clickable { open = if (region.id in open) open - region.id else open + region.id },
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(region.displayName(L10n.vietnamese), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                        Small(L("${all.size} tỉnh, thành phố", "${all.size} provinces and cities"))
                                    }
                                    val count = remember(states) { all.count { packs.isInstalled(it.id) } }
                                    if (count > 0) Pill("$count/${all.size}")
                                    Icon(if (isOpen) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (isOpen) for (p in shown) rows.ProvinceRow(p)
                            }
                        }
                    }
                }
                if (search.isEmpty()) {
                    // Region maps downloaded with an earlier version: they keep working.
                    val earlier = Region.entries.filter { regions.isInstalledOnDisk(it) || regionStates[it] is RegionState.Downloading }
                    if (earlier.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            GoSection(L("Gói miền đã tải trước đây", "Region maps from an earlier version")) {
                                for (r in earlier) EarlierRow(regions, r, regionStates[r] ?: RegionState.NotInstalled, regionManifest)
                            }
                            Footer(L(
                                "Vẫn dùng bình thường. Nếu muốn máy nhẹ hơn: tải các tỉnh bạn hay đi rồi xóa gói miền.",
                                "They still work. To save space, download the provinces you use, then delete the region map.",
                            ))
                        }
                    }
                    if (bytesOnDisk > 0) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            GoCard(Modifier.fillMaxWidth()) {
                                Box(Modifier.padding(16.dp)) { GoValueRow(L("Đang dùng trên máy", "Used on this phone"), packs.formatBytes(bytesOnDisk)) }
                            }
                            Footer(L(
                                "Gói được nén khi tải nên lúc mở ra chiếm nhiều chỗ hơn. Đường chung của hai tỉnh giáp nhau chỉ lưu một lần.",
                                "Packs are compressed for the download, so they take more space once unpacked. Roads that two neighbouring provinces share are stored once.",
                            ))
                        }
                    }
                }
                Spacer(Modifier.navigationBarsPadding().height(24.dp))
            }
        }
    }

    deleting?.let { id ->
        val name = OfflinePackManager.name(id)
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(L("Xóa bản đồ $name?", "Delete the $name map?")) },
            confirmButton = {
                TextButton(onClick = { packs.delete(id); deleting = null }) {
                    Text(L("Xóa", "Delete"), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(L("Hủy", "Cancel")) } },
        )
    }
}

/** What the pack rows need; [states] and [catalog] are read so the rows redraw when they change. */
private class RowContext(
    val packs: OfflinePackManager,
    val states: Map<String, State>,
    val catalog: PackCatalog?,
    val onDelete: (String) -> Unit,
) {
    @Composable
    fun ProvinceRow(p: Province) = PackRow(p.id, p.displayName(L10n.vietnamese), p.formerNote(L10n.vietnamese))

    @Composable
    fun PackRow(id: String, title: String, note: String?) {
        val state = packs.state(id, states)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (state is State.Installed) {
                    Icon(Icons.Filled.CheckCircle, null, tint = Color(0xFF34C759), modifier = Modifier.padding(end = 8.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(title, fontWeight = FontWeight.SemiBold)
                    if (note != null) Small(note)
                    detail(id, state)?.let { Small(it) }
                }
                when (state) {
                    State.NotInstalled -> TealButton(L("Tải về", "Download")) { packs.download(id) }
                    State.Waiting, is State.Downloading -> TextButton(onClick = { packs.cancel(id) }) { Text(L("Hủy", "Cancel"), color = GoViaColors.Teal) }
                    State.Unpacking -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = GoViaColors.Teal)
                    is State.Installed -> DeleteButton(title) { onDelete(id) }
                    is State.Failed -> {
                        TealButton(L("Thử lại", "Retry")) { packs.download(id) }
                        if (packs.isInstalled(id)) DeleteButton(title) { onDelete(id) }
                    }
                }
            }
            if (state is State.Downloading && state.total > 0) {
                LinearProgressIndicator(
                    progress = { (state.written.toFloat() / state.total).coerceIn(0f, 1f) }, Modifier.fillMaxWidth(), color = GoViaColors.Teal,
                )
            }
            if (state is State.Failed) Text(state.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }

    private fun detail(id: String, state: State): String? {
        val size = packs.info(id)?.let { packs.formatBytes(it.sizeBytes) }
        return when (state) {
            State.NotInstalled, is State.Failed -> size
            State.Waiting -> L("Đang chờ tải…", "Waiting…")
            is State.Downloading -> "${packs.formatBytes(state.written)} / ${packs.formatBytes(state.total)}"
            State.Unpacking -> L("Đang xử lý…", "Processing…")
            is State.Installed -> {
                val day = state.version.split(".").take(3).joinToString(".")
                listOfNotNull(L("Đã tải", "Downloaded"), size, day).joinToString(" · ")
            }
        }
    }
}

@Composable
private fun EarlierRow(manager: OfflineMapManager, region: Region, st: RegionState, manifest: OfflineMapManager.Manifest?) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(region.displayName, fontWeight = FontWeight.SemiBold)
                when (st) {
                    is RegionState.Installed -> Small("${manager.formatBytes(st.sizeBytes)} · ${st.version}")
                    is RegionState.Downloading -> Small("${manager.formatBytes(st.written)} / ${if (st.total > 0) manager.formatBytes(st.total) else "…"}")
                    is RegionState.Failed -> Text(st.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    RegionState.Checking, RegionState.NotInstalled -> Small(L("Đang chuẩn bị tải…", "Preparing download…"))
                }
            }
            when (st) {
                RegionState.Checking, is RegionState.Downloading ->
                    TextButton(onClick = { manager.cancelDownload(region) }) { Text(L("Hủy", "Cancel"), color = GoViaColors.Teal) }
                is RegionState.Failed -> TealButton(L("Thử lại", "Retry")) { manager.startDownload(region) }
                is RegionState.Installed, RegionState.NotInstalled -> {
                    // manifest is read so the button shows once the catalogue is in.
                    if (manifest != null && manager.hasUpdate(region)) TealButton(L("Cập nhật", "Update")) { manager.startDownload(region) }
                    DeleteButton(region.displayName) { manager.deleteRegion(region) }
                }
            }
        }
        if (st is RegionState.Downloading) {
            LinearProgressIndicator(progress = { st.progress.toFloat() }, Modifier.fillMaxWidth(), color = GoViaColors.Teal)
        }
    }
}

@Composable
private fun Small(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Footer(text: String) = Small(text, Modifier.padding(horizontal = 10.dp))

@Composable
private fun TealButton(text: String, onClick: () -> Unit) =
    Button(onClick = onClick, colors = ButtonDefaults.buttonColors(containerColor = GoViaColors.Teal, contentColor = Color.White)) { Text(text) }

@Composable
private fun DeleteButton(name: String, onClick: () -> Unit) =
    IconButton(onClick = onClick) {
        Icon(Icons.Filled.Delete, L("Xóa $name", "Delete $name"), tint = MaterialTheme.colorScheme.error)
    }
