package com.nhavo.govia.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nhavo.govia.android.L
import com.nhavo.govia.android.watch.WatchSettingsStore
import com.nhavo.govia.core.watchproto.ClockZone
import com.nhavo.govia.core.watchproto.Frac
import com.nhavo.govia.core.watchproto.WatchConfig
import com.nhavo.govia.core.watchproto.WatchConfig.FaceShape
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The draggable widgets on the watch screen. */
private enum class Slot { TRIP, SL, EXT1, EXT2, CLK }

private fun Slot.label() = when (this) {
    Slot.TRIP -> L("4 thông số", "Trip box")
    Slot.SL -> L("Tốc độ", "Speed")
    Slot.EXT1 -> "ext1"
    Slot.EXT2 -> "ext2"
    Slot.CLK -> L("Giờ", "Clock")
}

private fun WatchConfig.point(slot: Slot): Frac {
    val round = faceShape == FaceShape.ROUND
    return when (slot) {
        Slot.TRIP -> if (round) hudTripRound else hudTripRect
        Slot.SL -> if (round) hudSlRound else hudSlRect
        Slot.EXT1 -> if (round) hudExt1Round else hudExt1Rect
        Slot.EXT2 -> if (round) hudExt2Round else hudExt2Rect
        Slot.CLK -> if (round) clockRound else clockRect
    }
}

private fun WatchConfig.withPoint(slot: Slot, p: Frac): WatchConfig {
    val round = faceShape == FaceShape.ROUND
    return when (slot) {
        Slot.TRIP -> if (round) copy(hudTripRound = p) else copy(hudTripRect = p)
        Slot.SL -> if (round) copy(hudSlRound = p) else copy(hudSlRect = p)
        Slot.EXT1 -> if (round) copy(hudExt1Round = p) else copy(hudExt1Rect = p)
        Slot.EXT2 -> if (round) copy(hudExt2Round = p) else copy(hudExt2Rect = p)
        Slot.CLK -> if (round) copy(clockRound = p) else copy(clockRect = p)
    }
}

/** iOS `WatchSettings.resetHudDefaults`: every position of both face shapes back to the defaults. */
private fun WatchConfig.resetHud(): WatchConfig {
    val d = WatchConfig()
    return copy(
        clockRect = ClockZone.defaultPoint(FaceShape.RECTANGLE), clockRound = ClockZone.defaultPoint(FaceShape.ROUND),
        hudTripRect = d.hudTripRect, hudSlRect = d.hudSlRect, hudExt1Rect = d.hudExt1Rect, hudExt2Rect = d.hudExt2Rect,
        hudTripRound = d.hudTripRound, hudSlRound = d.hudSlRound, hudExt1Round = d.hudExt1Round, hudExt2Round = d.hudExt2Round,
    )
}

/** Keeps a widget in its corridor (iOS `HudLayoutPicker.clamp`). */
private fun clamp(raw: Frac, slot: Slot, shape: FaceShape): Frac {
    if (slot == Slot.CLK) return ClockZone.clamp(raw, shape)
    // Left corridor: keeps the whole widget inside 0..32 %, above the turn panel.
    val minX = if (shape == FaceShape.ROUND) 0.16 else 0.12
    val maxX = 0.26
    val minY = if (shape == FaceShape.ROUND) 0.18 else 0.12
    val maxY = if (slot == Slot.SL) 0.77 else 0.68
    return Frac(min(max(raw.x, minX), maxX), min(max(raw.y, minY), maxY))
}

/** Look of one widget box: size as fractions of the screen and colours. */
private class Widget(
    val slot: Slot, val text: String, val w: Float, val h: Float, val tint: Color,
    val textColor: Color = Color.White, val border: Color? = null, val circle: Boolean = false,
)

/**
 * HUD layout editor for the watch screen (port of iOS `HudLayoutPicker`): the trip box, the speed limit and the
 * spare slots move in the left corridor (x 0..32 %), the time pill in the right one (x ≥ 66 %, [ClockZone]);
 * the middle stays free for the arrow and the route. A drag moves the widget under the finger and is saved when
 * the finger lifts.
 */
@Composable
fun HudLayoutPicker(store: WatchSettingsStore, showSpeedLimit: Boolean) {
    val prefs by store.prefs.collectAsState()
    val saved = prefs.config
    // The position being dragged; written to the store on release, like iOS commits on drag end.
    var dragging by remember { mutableStateOf<Pair<Slot, Frac>?>(null) }
    val config = dragging?.let { (slot, p) -> saved.withPoint(slot, p) } ?: saved
    val shape = config.faceShape
    var selected by rememberSaveable { mutableStateOf(Slot.TRIP) }
    var showSpare by rememberSaveable { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current

    val widgets = buildList {
        add(Widget(Slot.TRIP, "42 km/h\n3,2 km\n6 phút", 0.22f, 0.24f, Color(0.16f, 0.16f, 0.16f)))
        add(Widget(Slot.SL, "50", 0.14f, 0.12f, Color.White, textColor = Color.Black, border = Color.Red, circle = true))
        if (showSpare) {
            add(Widget(Slot.EXT1, "EXT 1", 0.20f, 0.08f, Color(0xFF5856D6)))
            add(Widget(Slot.EXT2, "EXT 2", 0.20f, 0.08f, Color(0xFFFF9500)))
        }
        if (config.showClock) add(Widget(Slot.CLK, "09:41", 0.19f, 0.07f, Color(0.18f, 0.18f, 0.18f)))
    }
    val latestWidgets by rememberUpdatedState(widgets)
    val latestConfig by rememberUpdatedState(config)

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column {
            Text(L("Bố cục HUD trên đồng hồ", "Watch HUD layout"))
            Text(
                L("Chạm chọn ô rồi kéo trong hành lang trái / phải", "Tap a widget and drag within left / right corridor"),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Segmented(listOf(L("Vuông", "Square"), L("Tròn", "Round")), shape.ordinal) { i ->
            store.update { it.copy(config = it.config.copy(faceShape = FaceShape.entries[i])) }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(L("Hiện khung mẫu ext1 / ext2", "Preview spare slots ext1 / ext2"), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            Switch(checked = showSpare, onCheckedChange = { showSpare = it })
        }

        val (sw, sh) = ClockZone.screen(shape)
        val aspect = (sw / sh).toFloat()
        BoxWithConstraints(
            Modifier.align(Alignment.CenterHorizontally)
                .widthIn(max = if (shape == FaceShape.RECTANGLE) 210.dp else 230.dp)
                .fillMaxWidth().aspectRatio(aspect),
        ) {
            val density = LocalDensity.current
            val wPx = constraints.maxWidth.toFloat()
            val hPx = constraints.maxHeight.toFloat()
            val maxW = maxWidth   // captured here: the inner Box scope cannot read maxWidth
            val faceShapeUi: Shape = if (shape == FaceShape.RECTANGLE) RoundedCornerShape(maxWidth * 0.18f) else CircleShape

            Box(
                Modifier.fillMaxSize().pointerInput(shape, wPx, hPx) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val hit = latestWidgets.lastOrNull { wd ->
                            val p = latestConfig.point(wd.slot)
                            val cx = p.x * wPx
                            val cy = p.y * hPx
                            kotlin.math.abs(down.position.x - cx) <= wd.w * wPx / 2 &&
                                kotlin.math.abs(down.position.y - cy) <= wd.h * hPx / 2
                        } ?: return@awaitEachGesture
                        down.consume()
                        selected = hit.slot
                        fun moveTo(pos: Offset) {
                            val norm = Frac(pos.x / max(1f, wPx).toDouble(), pos.y / max(1f, hPx).toDouble())
                            dragging = hit.slot to clamp(norm, hit.slot, shape)
                        }
                        moveTo(down.position)
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            change.consume()
                            moveTo(change.position)
                        }
                        dragging?.let { (slot, p) -> store.update { it.copy(config = it.config.withPoint(slot, p)) } }
                        dragging = null
                    }
                },
            ) {
                Canvas(Modifier.fillMaxSize().clip(faceShapeUi)) { drawFace(config.showClock) }
                Box(Modifier.fillMaxSize().border(3.5.dp, Color(0.35f, 0.35f, 0.35f), faceShapeUi))
                Icon(
                    Icons.Filled.Navigation, null, tint = Color.White,
                    modifier = Modifier.size(maxW * 0.08f).offset { centered(0.52f * wPx, 0.60f * hPx, (maxW * 0.08f).roundToPx()) },
                )
                for (wd in widgets) {
                    val p = config.point(wd.slot)
                    val active = selected == wd.slot
                    val boxW = with(density) { (wd.w * wPx).toDp() }
                    val boxH = with(density) { (wd.h * hPx).toDp() }
                    val boxShape = if (wd.circle) CircleShape else RoundedCornerShape(8.dp)
                    val stroke = when {
                        active -> GoViaColors.Teal
                        wd.border != null -> wd.border
                        else -> Color.White.copy(alpha = 0.25f)
                    }
                    val strokeWidth = if (active) 2.5.dp else if (wd.border != null) 2.dp else 1.dp
                    Box(
                        Modifier
                            .offset {
                                IntOffset(
                                    (p.x * wPx - wd.w * wPx / 2).roundToInt(),
                                    (p.y * hPx - wd.h * hPx / 2).roundToInt(),
                                )
                            }
                            .size(boxW, boxH)
                            .alpha(if (wd.slot == Slot.SL && !showSpeedLimit) 0.45f else 1f)
                            .background(wd.tint, boxShape)
                            .border(strokeWidth, stroke, boxShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            wd.text, color = wd.textColor, fontSize = if (wd.circle) 11.sp else 9.sp,
                            fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, lineHeight = 11.sp,
                        )
                    }
                }
            }
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                L("Đang chọn: ${selected.label()}", "Selected: ${selected.label()}"), Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                store.update { it.copy(config = it.config.resetHud()) }
            }) { Text(L("Đặt lại mặc định", "Reset defaults"), fontWeight = FontWeight.SemiBold) }
        }
    }
}

private fun centered(cx: Float, cy: Float, sizePx: Int) = IntOffset((cx - sizePx / 2f).roundToInt(), (cy - sizePx / 2f).roundToInt())

/** The fake watch screen: face, route and arrow, bottom turn panel, corridor highlights. */
private fun DrawScope.drawFace(showClock: Boolean) {
    val w = size.width
    val h = size.height
    drawRect(Color(0.08f, 0.08f, 0.08f))
    val route = Path().apply {
        moveTo(w * 0.52f, h * 0.72f)
        lineTo(w * 0.52f, h * 0.40f)
        lineTo(w * 0.42f, h * 0.24f)
    }
    drawPath(route, GoViaColors.Teal.copy(alpha = 0.6f), style = Stroke(5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawRect(Color.White.copy(alpha = 0.14f), topLeft = Offset(0f, h * 0.78f), size = Size(w, h * 0.22f))

    val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
    fun corridor(cx: Float, width: Float, fill: Color, edge: Color) {
        val topLeft = Offset(w * cx - w * width / 2, h * 0.38f - h * 0.36f)
        val sz = Size(w * width, h * 0.72f)
        drawRect(fill, topLeft, sz)
        val inset = 0.5.dp.toPx()
        drawRect(edge, topLeft + Offset(inset, inset), Size(sz.width - 2 * inset, sz.height - 2 * inset), style = Stroke(1.dp.toPx(), pathEffect = dash))
    }
    corridor(0.16f, 0.32f, GoViaColors.Teal.copy(alpha = 0.08f), GoViaColors.Teal.copy(alpha = 0.35f))
    if (showClock) corridor(0.83f, 0.34f, Color.White.copy(alpha = 0.06f), Color.White.copy(alpha = 0.28f))
}

@Composable
private fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEachIndexed { i, text -> FilterChip(selected = i == selected, onClick = { onSelect(i) }, label = { Text(text) }) }
    }
}
