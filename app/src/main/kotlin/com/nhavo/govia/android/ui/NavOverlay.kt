package com.nhavo.govia.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.Dp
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.animation.AnimatedContent
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.runtime.remember
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Replay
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
fun NavOverlay(engine: NavEngine, onStart: (simulate: Boolean) -> Unit, modifier: Modifier = Modifier, bottomInset: Dp = 0.dp) {
    val s by engine.state.collectAsState()
    val vi = L10n.vietnamese
    val scheme = MaterialTheme.colorScheme
    val bottomPad = Modifier.navigationBarsPadding().padding(start = 12.dp, end = 12.dp, bottom = bottomInset + 4.dp)
    Box(modifier.fillMaxSize()) {
        when (s.phase) {
            NavPhase.IDLE -> s.error?.let { message ->
                GoCard(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(12.dp).fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
                    Row(Modifier.padding(start = 18.dp, top = 8.dp, bottom = 8.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(message, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = engine::dismissError) { Text("OK") }
                    }
                }
            }

            NavPhase.ROUTING -> GoCard(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(12.dp).fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
                Row(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 3.dp, color = GoViaColors.Teal)
                    Text(L("Đang tìm đường...", "Finding routes..."), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    TextButton(onClick = engine::cancel) { Text(L("Hủy", "Cancel")) }
                }
            }

            NavPhase.CHOOSING -> GoCard(Modifier.align(Alignment.BottomCenter).fillMaxWidth().then(bottomPad)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.Flag, contentDescription = null, Modifier.size(20.dp), tint = GoViaColors.Teal)
                        Text(s.destination?.name.orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    s.routes.forEachIndexed { i, r ->
                        val on = i == s.selected
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                                .background(if (on) GoViaColors.Teal.copy(alpha = 0.10f) else scheme.onSurface.copy(alpha = 0.04f))
                                .border(if (on) 1.5.dp else 0.dp, if (on) GoViaColors.Teal else Color.Transparent, RoundedCornerShape(16.dp))
                                .clickable { engine.selectRoute(i) }.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(NavText.duration(r.duration, vi), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                                // iOS: "N rẽ · Offline" for routes from the on-phone Valhalla engine.
                                val detail = listOfNotNull(
                                    if (i == 0) L("Nhanh nhất", "Fastest") else null,
                                    if (r.source == RouteSource.VALHALLA) L("${r.turns.size} rẽ · Offline", "${r.turns.size} turns · Offline") else null,
                                ).joinToString("  ·  ")
                                if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                            }
                            Text(NavText.distance(r.distance), style = MaterialTheme.typography.titleMedium, color = scheme.onSurfaceVariant)
                        }
                    }
                    WatchModeQuickRow()
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        GoPrimaryButton(L("Bắt đầu", "Start"), onClick = { onStart(false) }, modifier = Modifier.weight(1f))
                        if (s.simEnabled) GoSoftButton(L("Giả lập", "Simulate"), onClick = { onStart(true) })
                        GoSoftButton(L("Hủy", "Cancel"), onClick = engine::cancel)
                    }
                }
            }

            NavPhase.NAVIGATING -> {
                // Top banner: next turn; current speed and limit under it, on the left (iOS).
                Column(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(12.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    Modifier.fillMaxWidth()
                        .shadow(10.dp, RoundedCornerShape(28.dp)).clip(RoundedCornerShape(28.dp)).background(GoViaColors.Gradient),
                ) {
                    Column {
                        Row(Modifier.padding(horizontal = 18.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            val turn = s.nextTurn
                            if (s.arrived) {
                                TurnBadge(Icons.Filled.Flag)
                                Column(Modifier.weight(1f)) {
                                    Text(L("Đã đến nơi", "You have arrived"), fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                    Text(s.destination?.name.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.White.copy(alpha = 0.85f))
                                }
                            } else if (turn != null) {
                                TurnBadge(turnIcon(turn.direction))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        NavText.distance(s.metersToTurn ?: turn.distance),
                                        fontSize = 32.sp, fontWeight = FontWeight.Bold, color = Color.White,
                                    )
                                    val street = if (turn.direction == "arrive") s.destination?.name.orEmpty() else turn.street
                                    Text(
                                        GuidanceTracker.action(turn.direction, vi).replaceFirstChar { it.uppercase() } +
                                            if (street.isNotEmpty()) "  ·  $street" else "",
                                        maxLines = 2, overflow = TextOverflow.Ellipsis, color = Color.White.copy(alpha = 0.9f),
                                        style = MaterialTheme.typography.bodyLarge,
                                    )
                                }
                            } else {
                                TurnBadge(Icons.Filled.Straight)
                                Text(L("Đi thẳng", "Continue straight"), Modifier.weight(1f), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            }
                        }
                        if (s.rerouting) {
                            Text(
                                L("Đang tìm đường mới...", "Finding a new route..."),
                                Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.18f)).padding(horizontal = 18.dp, vertical = 8.dp),
                                color = Color.White, style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
                if (!s.arrived) {
                    Box(Modifier.shadow(6.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp)).background(scheme.surface).padding(horizontal = 12.dp, vertical = 8.dp)) {
                        SpeedBadge(s.speedKmh, s.speedLimit)
                    }
                }
                }

                // iOS RouteSimulatorPanel: a drawer on the left edge, above the bottom bar, folded by default.
                if (s.simEnabled && !s.arrived) {
                    SimulatorPanel(
                        engine, s,
                        Modifier.align(Alignment.BottomStart).navigationBarsPadding().padding(bottom = bottomInset + 120.dp),
                    )
                }

                // iOS bottom bar: ETA, time, distance, expand, end. Opened it also has the alert, what the watch shows,
                // voice and Send again.
                RouteBar(engine, s, Modifier.align(Alignment.BottomCenter).fillMaxWidth().then(bottomPad))
            }
        }
    }
}

@Composable
private fun TurnBadge(icon: ImageVector) {
    Box(Modifier.size(56.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, Modifier.size(36.dp), tint = Color.White)
    }
}

/** Current speed with the road's limit next to it as a small red-ring sign. */
@Composable
private fun SpeedBadge(speed: Int, limit: Int) {
    val over = limit > 0 && speed > limit
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("$speed", fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, color = if (over) GoViaColors.Danger else MaterialTheme.colorScheme.onSurface)
            Text("km/h", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
        }
        if (limit > 0) Box(
            Modifier.size(38.dp).background(Color.White, CircleShape).border(3.dp, GoViaColors.Danger, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Text("$limit", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color(0xFF101A1C), maxLines = 1, softWrap = false) }
    }
}

/** iOS `RouteSimulatorPanel`: folded it is a small pill; open it has play/pause, restart, -100 m, off route and the speeds. */
@Composable
private fun SimulatorPanel(engine: NavEngine, s: com.nhavo.govia.android.nav.NavState, modifier: Modifier = Modifier) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    val playing = s.simulating && s.simSpeedKmh > 0
    AnimatedContent(expanded, modifier, label = "sim") { open ->
        if (!open) {
            Row(
                Modifier.padding(start = 8.dp).shadow(8.dp, CircleShape).clip(CircleShape).background(scheme.surface.copy(alpha = 0.92f))
                    .clickable { expanded = true }.padding(horizontal = 11.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(if (playing) Icons.Filled.PlayCircle else Icons.Filled.Build, contentDescription = L("Mở bảng giả lập", "Expand simulator"),
                    Modifier.size(18.dp), tint = if (playing) Color(0xFF34C759) else GoViaColors.Teal)
                Icon(Icons.Filled.ChevronRight, contentDescription = null, Modifier.size(14.dp), tint = scheme.onSurfaceVariant)
            }
        } else {
            Column(
                Modifier.padding(horizontal = 12.dp).fillMaxWidth().shadow(10.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp))
                    .background(scheme.surface.copy(alpha = 0.94f)).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SimCircle(onClick = { expanded = false }, bg = scheme.onSurface.copy(alpha = 0.1f)) {
                        Icon(Icons.Filled.ChevronLeft, contentDescription = L("Thu gọn giả lập", "Collapse simulator"), Modifier.size(16.dp))
                    }
                    Icon(Icons.Filled.PlayCircle, contentDescription = null, Modifier.size(18.dp), tint = if (playing) Color(0xFF34C759) else Color(0xFF8E44AD))
                    Text(L("Giả lập", "Test"), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text("${s.simDistM}/${s.simTotalM}m", fontSize = 11.sp, color = scheme.onSurfaceVariant, maxLines = 1, modifier = Modifier.weight(1f))
                    if (s.simOffRoute) Text("OFF", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFFFF9500))
                    SimCircle(onClick = engine::simTogglePlay, bg = GoViaColors.Teal.copy(alpha = 0.2f)) {
                        Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = null, Modifier.size(18.dp))
                    }
                    SimCircle(onClick = engine::simReset, bg = scheme.onSurface.copy(alpha = 0.1f)) {
                        Icon(Icons.Filled.Replay, contentDescription = L("Chạy lại", "Restart"), Modifier.size(18.dp))
                    }
                    SimPill("-100m", Color(0xFF007AFF).copy(alpha = 0.2f), scheme.onSurface, engine::simJumpBeforeTurn)
                    SimPill(L("Lệch", "Off"), Color(0xFFFF9500).copy(alpha = 0.22f), Color(0xFFFF9500), engine::simOffRoute)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NavEngine.SIM_SPEEDS.forEach { kmh ->
                        val active = s.simSpeedKmh.toInt() == kmh.toInt()
                        Box(
                            Modifier.weight(1f).clip(CircleShape).background(if (active) GoViaColors.Teal else scheme.onSurface.copy(alpha = 0.08f))
                                .clickable { engine.setSimSpeed(kmh) }.padding(vertical = 5.dp),
                            contentAlignment = Alignment.Center,
                        ) { Text("${kmh.toInt()}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (active) Color.White else scheme.onSurface) }
                    }
                    Text("km/h", fontSize = 11.sp, color = scheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun SimCircle(onClick: () -> Unit, bg: Color, content: @Composable () -> Unit) {
    Box(Modifier.size(28.dp).clip(CircleShape).background(bg).clickable(onClick = onClick), contentAlignment = Alignment.Center) { content() }
}

@Composable
private fun SimPill(text: String, bg: Color, fg: Color, onClick: () -> Unit) {
    Text(
        text, Modifier.clip(CircleShape).background(bg).clickable(onClick = onClick).padding(horizontal = 7.dp, vertical = 5.dp),
        fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1,
    )
}

/** iOS `collapsedRouteBar` with the card under it: folded by default so the map stays visible. */
@Composable
private fun RouteBar(engine: NavEngine, s: com.nhavo.govia.android.nav.NavState, modifier: Modifier = Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val session = androidx.compose.runtime.remember { com.nhavo.govia.android.watch.WatchSession.get(context) }
    val sending by session.isSending.collectAsState()
    val status by session.status.collectAsState()
    var expanded by rememberSaveable { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    val vi = L10n.vietnamese
    GoCard(modifier) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            s.alert?.let { a ->
                Text(
                    "${a.title} · ${NavText.distance(a.distanceMeters.toDouble())}",
                    Modifier.fillMaxWidth(), color = scheme.error, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (expanded && !s.arrived) {
                WatchModeQuickRow()
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GoPrimaryButton(
                        if (sending) L("Đang gửi...", "Sending...") else L("Gửi lại sang đồng hồ", "Send to watch again"),
                        onClick = session::resend, modifier = Modifier.weight(1f), enabled = !sending,
                    )
                    Box(
                        Modifier.size(48.dp).clip(CircleShape).background(scheme.onSurface.copy(alpha = 0.07f)).clickable(onClick = engine::toggleMute),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(if (s.muted) Icons.Filled.VolumeOff else Icons.Filled.VolumeUp, contentDescription = L("Giọng nói", "Voice"), Modifier.size(22.dp))
                    }
                }
                status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 2) }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val eta = remember(s.remainingSeconds.toLong() / 60) {
                    java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date(System.currentTimeMillis() + (maxOf(60.0, s.remainingSeconds) * 1000).toLong()))
                }
                BarFigure(if (s.arrived) "--:--" else eta, L("Giờ đến", "ETA"), GoViaColors.Teal, Modifier)
                BarFigure(NavText.duration(s.remainingSeconds, vi), L("Thời gian", "Time"), scheme.onSurface, Modifier.weight(1f))
                BarFigure(NavText.distance(s.remainingMeters), L("Quãng đường", "Distance"), scheme.onSurface, Modifier.weight(1f))
                Box(
                    Modifier.size(38.dp).clip(CircleShape).background(scheme.onSurface.copy(alpha = 0.08f)).clickable { expanded = !expanded },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(if (expanded) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowUp,
                        contentDescription = if (expanded) L("Thu gọn", "Collapse") else L("Mở rộng", "Expand"), Modifier.size(22.dp))
                }
                Box(
                    Modifier.size(38.dp).clip(CircleShape).background(GoViaColors.Danger).clickable(onClick = engine::cancel),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Close, contentDescription = L("Kết thúc dẫn đường", "End navigation"), Modifier.size(18.dp), tint = Color.White)
                }
            }
        }
    }
}

@Composable
private fun BarFigure(value: String, label: String, color: Color, modifier: Modifier) {
    Column(modifier) {
        Text(value, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = color, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}
