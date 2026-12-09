package com.nhavo.govia.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nhavo.govia.android.L
import com.nhavo.govia.android.watch.WatchSettingsStore
import com.nhavo.govia.core.watchproto.WatchConfig.FaceShape
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Swift `Double.rounded()`: halves away from zero. */
private fun Double.swiftRound(): Int = (if (this >= 0) floor(this + 0.5) else -floor(-this + 0.5)).toInt()

/**
 * Watch-face dial to drag-rotate the wrist angle offset (`wo`, -90°..+90°) (port of iOS `WristAnglePicker`):
 * the knob runs on the upper half circle, snaps near 0/±30/±45/±90, and the value is saved when the finger lifts.
 */
@Composable
fun WristAnglePicker(store: WatchSettingsStore) {
    val prefs by store.prefs.collectAsState()
    var dragging by remember { mutableStateOf<Int?>(null) }
    val value = dragging ?: prefs.config.wristOffsetDeg
    val saved by rememberUpdatedState(prefs.config.wristOffsetDeg)
    val round = prefs.config.faceShape == FaceShape.ROUND
    var lastSnap by remember { mutableIntStateOf(0) }
    val haptic = LocalHapticFeedback.current
    fun commit(deg: Int) = store.update { it.copy(config = it.config.copy(wristOffsetDeg = deg)) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(L("Bù góc đeo cổ tay", "Wrist angle offset"))
                Text(
                    L("Kéo mũi tên để xoay bản đồ theo góc nhìn tay lái", "Drag the arrow to tilt the map to your wrist angle"),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                if (value > 0) "+$value°" else "$value°", fontWeight = FontWeight.SemiBold,
                color = if (value == 0) MaterialTheme.colorScheme.onSurfaceVariant else GoViaColors.Teal,
            )
        }

        // The watch turns road and arrow counter-clockwise for a positive offset (+30° = left tilt).
        val visualDeg = -value.toFloat()
        val bodyShape = if (round) CircleShape else RoundedCornerShape(34.dp)
        Box(
            Modifier.size(170.dp, 196.dp).clip(bodyShape).background(Color(0.08f, 0.10f, 0.12f))
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        fun update(pos: Offset) {
                            val dx = (pos.x - size.width / 2f).toDouble()
                            val dy = (size.height / 2f - pos.y).toDouble()
                            val deg = (atan2(dx, dy) * 180 / PI).swiftRound()
                            var clamped = max(-90, min(90, -deg))
                            for (snap in listOf(-90, -45, -30, 0, 30, 45, 90)) {
                                if (abs(clamped - snap) <= 2) { clamped = snap; break }
                            }
                            if (clamped != (dragging ?: saved)) {
                                dragging = clamped
                                if ((clamped == 0 || abs(clamped) == 30 || abs(clamped) == 45 || abs(clamped) == 90) && lastSnap != clamped) {
                                    lastSnap = clamped
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                            }
                        }
                        down.consume()
                        update(down.position)
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            change.consume()
                            update(change.position)
                        }
                        dragging?.let(::commit)
                        dragging = null
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.matchParentSize()) {
                val c = Offset(size.width / 2, size.height / 2)
                val r = min(size.width, size.height) * 0.42f
                // Reference half circle -90°..+90°.
                drawArc(
                    Color.White.copy(alpha = 0.18f), startAngle = 180f, sweepAngle = 180f, useCenter = false,
                    topLeft = Offset(c.x - r, c.y - r), size = androidx.compose.ui.geometry.Size(2 * r, 2 * r),
                    style = Stroke(4.dp.toPx(), cap = StrokeCap.Round),
                )
                for (tick in listOf(-90.0, -45.0, 0.0, 45.0, 90.0)) {
                    val t = tick * PI / 180
                    val outer = if (tick == 0.0) r + 8.dp.toPx() else r + 5.dp.toPx()
                    val inner = if (tick == 0.0) r - 6.dp.toPx() else r - 4.dp.toPx()
                    drawLine(
                        Color.White.copy(alpha = 0.45f),
                        Offset(c.x + (sin(t) * outer).toFloat(), c.y - (cos(t) * outer).toFloat()),
                        Offset(c.x + (sin(t) * inner).toFloat(), c.y - (cos(t) * inner).toFloat()),
                        strokeWidth = 2.dp.toPx(),
                    )
                }
                // Road line turned like the watch draws it.
                rotate(visualDeg, c) {
                    drawLine(GoViaColors.Teal, Offset(c.x, c.y + r * 0.65f), Offset(c.x, c.y - r * 0.72f), 6.dp.toPx(), StrokeCap.Round)
                }
                // Knob on the arc.
                val rad = visualDeg * PI / 180
                val knob = Offset(c.x + (sin(rad) * r).toFloat(), c.y - (cos(rad) * r).toFloat())
                drawCircle(GoViaColors.Teal, 11.dp.toPx(), knob)
                drawCircle(Color.White, 11.dp.toPx(), knob, style = Stroke(2.5.dp.toPx()))
            }
            Icon(Icons.Filled.Navigation, null, tint = Color.White, modifier = Modifier.size(34.dp).rotate(visualDeg))
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((deg, label) in listOf(45 to "+45°", 30 to "+30°", 0 to "0°", -30 to "-30°", -45 to "-45°")) {
                val selected = value == deg
                Text(
                    label,
                    Modifier.weight(1f).clip(CircleShape)
                        .background(if (selected) GoViaColors.Teal else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                        .clickable { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); commit(deg) }
                        .padding(vertical = 6.dp),
                    color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
    }
}
