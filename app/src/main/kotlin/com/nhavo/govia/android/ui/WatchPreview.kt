package com.nhavo.govia.android.ui

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotateRad
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nhavo.govia.android.L
import com.nhavo.govia.core.watchproto.WatchRoute
import com.nhavo.govia.core.watchproto.XY
import kotlin.math.PI
import kotlin.math.atan2

/**
 * Draws the packed watch data the same way the watch does (north-up, start in the middle), so the route
 * can be checked on the phone before sending (port of iOS `WatchPreviewView`).
 */
@Composable
fun WatchPreview(route: WatchRoute, modifier: Modifier = Modifier) {
    var metersAcross by remember { mutableFloatStateOf(600f) }
    Column(modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(L("Bản đồ trên đồng hồ", "Map on the watch"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Canvas(
            Modifier.size(260.dp).clip(CircleShape).background(Color.Black)
                .border(6.dp, Color.Gray.copy(alpha = 0.5f), CircleShape),
        ) { drawWatchRoute(route, metersAcross.toDouble()) }
        Row(Modifier.fillMaxWidth().padding(horizontal = 32.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(L("Gần", "Near"), style = MaterialTheme.typography.bodySmall)
            Slider(value = metersAcross, onValueChange = { metersAcross = it }, valueRange = 200f..3000f, modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
            Text(L("Xa", "Far"), style = MaterialTheme.typography.bodySmall)
        }
        Text(
            L(
                "${route.route.size} điểm lộ trình · ${route.turns.size} chỗ rẽ · ${route.roads.size} đoạn đường",
                "${route.route.size} route points · ${route.turns.size} turns · ${route.roads.size} road pieces",
            ),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private val water = Color(0.055f, 0.165f, 0.247f)
private val roadStyle = listOf(
    Color(0.165f, 0.192f, 0.22f) to 2f,
    Color(0.227f, 0.267f, 0.302f) to 3f,
    Color(0.337f, 0.388f, 0.431f) to 5f,
    Color(0.478f, 0.533f, 0.58f) to 7f,
)
private val teal = Color(0.086f, 0.702f, 0.604f)
private val casing = Color(0.043f, 0.431f, 0.549f)

private fun DrawScope.drawWatchRoute(route: WatchRoute, metersAcross: Double) {
    // iOS draws in points; 1 dp here is the same size on screen.
    val px = density
    val scale = size.width / metersAcross
    val cx = size.width / 2
    val cy = size.height / 2
    fun point(p: XY) = Offset((cx + p.x * scale).toFloat(), (cy - p.y * scale).toFloat())
    fun path(pts: List<XY>, close: Boolean = false): Path = Path().apply {
        val first = pts.firstOrNull() ?: return@apply
        point(first).let { moveTo(it.x, it.y) }
        for (p in pts.drop(1)) point(p).let { lineTo(it.x, it.y) }
        if (close) close()
    }
    fun line(width: Float) = Stroke(width * px, cap = StrokeCap.Round, join = StrokeJoin.Round)

    // Same look as the watch: water, roads by class, route with casing, labels.
    for (ring in route.water) drawPath(path(ring, close = true), water)
    for (cls in 0..3) {
        for (road in route.roads) if (road.cls == cls) drawPath(path(road.points), roadStyle[cls].first, style = line(roadStyle[cls].second))
    }
    val routePath = path(route.route)
    drawPath(routePath, casing, style = line(10f))
    drawPath(routePath, teal, style = line(6f))

    for (turn in route.turns) {
        if (turn.at < route.route.size && turn.direction != "arrive") drawCircle(Color.White, 4 * px, point(route.route[turn.at]))
    }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(204, 204, 204)
        textSize = 8 * px
        textAlign = Paint.Align.CENTER
    }
    for (label in route.names.take(8)) {
        if (label.path.size < 2) continue
        val a = point(label.path[0])
        val b = point(label.path[label.path.size - 1])
        var angle = atan2(b.y - a.y, b.x - a.x)
        if (angle > PI / 2) angle -= PI.toFloat() else if (angle < -PI / 2) angle += PI.toFloat()
        val mid = point(label.path[label.path.size / 2])
        translate(mid.x, mid.y) {
            rotateRad(angle, pivot = Offset.Zero) {
                drawIntoCanvas { it.nativeCanvas.drawText(label.name, 0f, -(paint.ascent() + paint.descent()) / 2, paint) }
            }
        }
    }
    route.route.lastOrNull()?.let {
        val c = point(it)
        drawCircle(Color.White, 8 * px, c)
        drawCircle(teal, 5 * px, c)
    }
    drawCircle(Color.White, 7 * px, Offset(cx, cy))
    drawCircle(teal, 5 * px, Offset(cx, cy))
}
