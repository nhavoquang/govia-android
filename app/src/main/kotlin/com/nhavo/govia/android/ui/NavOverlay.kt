package com.nhavo.govia.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Straight
import androidx.compose.material.icons.filled.TurnLeft
import androidx.compose.material.icons.filled.TurnRight
import androidx.compose.material.icons.filled.TurnSharpLeft
import androidx.compose.material.icons.filled.TurnSharpRight
import androidx.compose.material.icons.filled.UTurnLeft
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nhavo.govia.android.L
import com.nhavo.govia.android.L10n
import com.nhavo.govia.android.nav.NavEngine
import com.nhavo.govia.android.nav.NavPhase
import com.nhavo.govia.core.model.RouteSource
import com.nhavo.govia.core.nav.GuidanceTracker
import com.nhavo.govia.core.nav.NavText

private fun turnIcon(direction: String): ImageVector = when (direction) {
    "left", "rb3" -> Icons.Filled.TurnLeft
    "right", "rb1" -> Icons.Filled.TurnRight
    "sharp_left" -> Icons.Filled.TurnSharpLeft
    "sharp_right" -> Icons.Filled.TurnSharpRight
    "uturn", "uturn_left", "uturn_right", "rb4" -> Icons.Filled.UTurnLeft
    "arrive" -> Icons.Filled.Flag
    else -> Icons.Filled.Straight
}

/** Route planning, route choice and the turn-by-turn HUD, drawn over the map (iOS NavHudOverlay + route sheet). */
@Composable
fun NavOverlay(engine: NavEngine, onStart: (simulate: Boolean) -> Unit, modifier: Modifier = Modifier) {
    val s by engine.state.collectAsState()
    val vi = L10n.vietnamese
    Box(modifier.fillMaxSize()) {
        when (s.phase) {
            NavPhase.IDLE -> s.error?.let { message ->
                Card(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(12.dp).fillMaxWidth()) {
                    Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(message, Modifier.weight(1f))
                        TextButton(onClick = engine::dismissError) { Text("OK") }
                    }
                }
            }

            NavPhase.ROUTING -> Card(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(12.dp).fillMaxWidth()) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                    Text(L("Đang tìm đường...", "Finding routes..."), Modifier.weight(1f))
                    TextButton(onClick = engine::cancel) { Text(L("Hủy", "Cancel")) }
                }
            }

            NavPhase.CHOOSING -> Card(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(12.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(s.destination?.name.orEmpty(), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    s.routes.forEachIndexed { i, r ->
                        Row(
                            Modifier.fillMaxWidth().clickable { engine.selectRoute(i) },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = i == s.selected, onClick = { engine.selectRoute(i) })
                            Column(Modifier.weight(1f)) {
                                Text(
                                    NavText.duration(r.duration, vi) + "  ·  " + NavText.distance(r.distance),
                                    fontWeight = if (i == s.selected) FontWeight.SemiBold else FontWeight.Normal,
                                )
                                // iOS: "N rẽ · Offline" for routes from the on-phone Valhalla engine.
                                val detail = listOfNotNull(
                                    if (i == 0) L("Nhanh nhất", "Fastest") else null,
                                    if (r.source == RouteSource.VALHALLA) L("${r.turns.size} rẽ · Offline", "${r.turns.size} turns · Offline") else null,
                                ).joinToString("  ·  ")
                                if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onStart(false) }, Modifier.weight(1f)) { Text(L("Bắt đầu", "Start")) }
                        if (s.simEnabled) OutlinedButton(onClick = { onStart(true) }) { Text(L("Giả lập", "Simulate")) }
                        TextButton(onClick = engine::cancel) { Text(L("Hủy", "Cancel")) }
                    }
                }
            }

            NavPhase.NAVIGATING -> {
                // Top banner: next turn.
                Card(
                    Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(12.dp).fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = GoViaColors.Deep, contentColor = Color.White),
                ) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        val turn = s.nextTurn
                        if (s.arrived) {
                            Icon(Icons.Filled.Flag, contentDescription = null, Modifier.size(44.dp))
                            Column {
                                Text(L("Đã đến nơi", "You have arrived"), fontSize = 24.sp, fontWeight = FontWeight.Bold)
                                Text(s.destination?.name.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        } else if (turn != null) {
                            Icon(turnIcon(turn.direction), contentDescription = null, Modifier.size(44.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    NavText.distance(s.metersToTurn ?: turn.distance),
                                    fontSize = 28.sp, fontWeight = FontWeight.Bold,
                                )
                                val street = if (turn.direction == "arrive") s.destination?.name.orEmpty() else turn.street
                                Text(
                                    GuidanceTracker.action(turn.direction, vi).replaceFirstChar { it.uppercase() } +
                                        if (street.isNotEmpty()) "  ·  $street" else "",
                                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        } else {
                            Text(L("Đi thẳng", "Continue straight"), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    if (s.rerouting) {
                        Text(
                            L("Đang tìm đường mới...", "Finding a new route..."),
                            Modifier.padding(start = 16.dp, bottom = 12.dp), style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }

                // Bottom bar: remaining, mute, stop; simulator controls.
                Card(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(12.dp)) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        if (s.simulating && !s.arrived) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                NavEngine.SIM_SPEEDS.forEach { kmh ->
                                    FilterChip(
                                        selected = s.simSpeedKmh == kmh,
                                        onClick = { engine.setSimSpeed(kmh) },
                                        label = { Text(if (kmh == 0.0) "||" else "${kmh.toInt()}") },
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = engine::simJumpBeforeTurn) { Text(L("Tới gần chỗ rẽ", "Jump to next turn")) }
                                TextButton(onClick = engine::simOffRoute) { Text(L("Lệch tuyến", "Go off route")) }
                            }
                        }
                        s.alert?.let { a ->
                            Text(
                                "${a.title} · ${NavText.distance(a.distanceMeters.toDouble())}",
                                Modifier.fillMaxWidth().padding(bottom = 6.dp),
                                color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    NavText.duration(s.remainingSeconds, vi),
                                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    NavText.distance(s.remainingMeters),
                                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Column(Modifier.padding(end = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("${s.speedKmh}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                                Text(
                                    if (s.speedLimit > 0) "km/h · ${L("tối đa", "max")} ${s.speedLimit}" else "km/h",
                                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = engine::toggleMute) {
                                Icon(
                                    if (s.muted) Icons.Filled.VolumeOff else Icons.Filled.VolumeUp,
                                    contentDescription = L("Giọng nói", "Voice"),
                                )
                            }
                            Button(onClick = engine::cancel) {
                                Icon(Icons.Filled.Close, contentDescription = null, Modifier.size(18.dp))
                                Text(if (s.arrived) L("  Xong", "  Done") else L("  Kết thúc", "  End"))
                            }
                        }
                    }
                }
            }
        }
    }
}
