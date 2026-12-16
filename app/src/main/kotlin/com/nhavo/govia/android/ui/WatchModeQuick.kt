package com.nhavo.govia.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import com.nhavo.govia.android.L
import com.nhavo.govia.android.watch.WatchSession
import com.nhavo.govia.core.watchproto.WatchConfig

/**
 * iOS quick mode row on the route card: what the watch shows (2D Vector / 2.5D / 2D HD) and, for 2D HD, a palette button
 * with the map style menu. Same settings as the Settings tab; a change goes to the watch at once.
 */
@Composable
fun WatchModeQuickRow(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val session = remember { WatchSession.get(context) }
    val prefs by session.settings.prefs.collectAsState()
    val c = prefs.config
    val modes = c.availableModes
    fun modeLabel(m: WatchConfig.ViewMode) = when (m) {
        WatchConfig.ViewMode.VECTOR_2D -> "2D Vector"
        WatchConfig.ViewMode.COCKPIT_25D -> "2.5D"
        WatchConfig.ViewMode.TEXT_ONLY -> L("Chữ", "Text")
        WatchConfig.ViewMode.BIG_PICTURE -> "2D HD"
    }
    var menu by remember { mutableStateOf(false) }
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Watch, contentDescription = null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        GoSegmented(
            modes.map(::modeLabel), modes.indexOf(c.viewMode).coerceAtLeast(0),
            { i ->
                session.settings.update { it.copy(config = it.config.copy(viewMode = modes[i])) }
            },
            Modifier.weight(1f),
            compact = true,   // "2D Vector" fits beside the watch icon and the palette
        )
        if (c.viewMode == WatchConfig.ViewMode.BIG_PICTURE) {
            IconButton(onClick = { menu = true }, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Filled.Palette, contentDescription = L("Kiểu bản đồ 2D HD", "2D HD map style"), tint = GoViaColors.Teal)
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                // Same order as iOS.
                val styles = listOf(
                    WatchConfig.HdMapStyle.SATELLITE to L("Vệ tinh", "Satellite"),
                    WatchConfig.HdMapStyle.LIGHT_SIMPLE to L("Sáng đơn giản", "Simple Light"),
                    WatchConfig.HdMapStyle.LIGHT_MODERN to L("Hiện đại sáng", "Modern Light"),
                    WatchConfig.HdMapStyle.DARK_MODERN to L("Hiện đại tối", "Modern Dark"),
                    WatchConfig.HdMapStyle.DARK_SIMPLE to L("Tối đơn giản", "Simple Dark"),
                )
                for ((style, name) in styles) {
                    DropdownMenuItem(
                        text = { Text(name) },
                        leadingIcon = { if (style == c.hdStyle) Icon(Icons.Filled.Check, contentDescription = null) },
                        onClick = {
                            menu = false
                            session.settings.update { it.copy(config = it.config.copy(hdStyle = style)) }
                        },
                    )
                }
            }
        }
    }
}
