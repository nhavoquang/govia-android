package com.nhavo.govia.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Height the floating tab bar covers at the bottom of every screen (iOS `Theme.tabBarClearance`). */
val TabBarClearance: Dp = 88.dp

/** Soft page background: a faint teal and peach wash on the light theme (like the iOS app), plain on dark. */
@Composable
fun GoViaPageBackground(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.background.red < 0.3f
    val wash = if (dark) Brush.verticalGradient(listOf(scheme.background, scheme.background))
    else Brush.verticalGradient(0f to Color(0xFFFFEFE6), 0.35f to Color(0xFFEAF6F3), 1f to Color(0xFFF3F6F6))
    Box(modifier.fillMaxSize().background(wash)) { content() }
}

/** White rounded card with a hairline border and a soft shadow. */
@Composable
fun GoCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    color: Color = MaterialTheme.colorScheme.surface,
    shape: RoundedCornerShape = RoundedCornerShape(24.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    Surface(modifier = modifier, shape = shape, color = color, shadowElevation = 3.dp, border = border) {
        Column(if (onClick != null) Modifier.clip(shape).clickable(onClick = onClick) else Modifier, content = content)
    }
}

/**
 * Title above a card, then the card with its rows. With an [icon] the title gets a small coloured badge, so the
 * areas of a long page (Settings) are easy to tell apart.
 */
@Composable
fun GoSection(
    title: String, modifier: Modifier = Modifier, icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    tint: Color = GoViaColors.Teal, content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (icon == null) {
            Text(
                title, Modifier.padding(start = 10.dp),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Row(Modifier.padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).background(tint), contentAlignment = Alignment.Center) {
                    androidx.compose.material3.Icon(icon, contentDescription = null, Modifier.size(17.dp), tint = Color.White)
                }
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
        }
        GoCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp), content = content)
        }
    }
}

/** Big page title used by the three tabs. */
@Composable
fun GoPageTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.padding(start = 6.dp, top = 8.dp), style = MaterialTheme.typography.headlineMedium)
}

/** Label (and optional grey detail) on the left, a switch on the right. */
@Composable
fun GoSwitchRow(label: String, checked: Boolean, detail: String? = null, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(
            checked = checked, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = GoViaColors.Teal, checkedThumbColor = Color.White, checkedBorderColor = GoViaColors.Teal),
        )
    }
}

/** Label on the left, grey value on the right. */
@Composable
fun GoValueRow(label: String, value: String, valueColor: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text(value, color = valueColor, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
    }
}

/** Teal tappable text row. */
@Composable
fun GoLinkRow(label: String, onClick: () -> Unit) {
    Text(
        label, Modifier.fillMaxWidth().clickable(onClick = onClick),
        color = GoViaColors.Teal, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold,
    )
}

/** Label with a pill-shaped segmented control under it (replaces the rows of grey chips). */
@Composable
fun GoChoice(label: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        GoSegmented(options, selected, onSelect)
    }
}

@Composable
fun GoSegmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, compact: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    val scroll = options.size > 3
    Row(
        modifier.fillMaxWidth().clip(CircleShape).background(scheme.onSurface.copy(alpha = 0.06f)).padding(4.dp)
            .then(if (scroll) Modifier.horizontalScroll(rememberScrollState()) else Modifier),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEachIndexed { i, text ->
            val on = i == selected
            Box(
                Modifier
                    .then(if (scroll) Modifier else Modifier.weight(1f))
                    .heightIn(min = 38.dp)
                    .clip(CircleShape)
                    .background(if (on) scheme.surface else Color.Transparent)
                    .clickable { onSelect(i) }
                    .padding(horizontal = if (compact) 4.dp else 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text, fontSize = if (compact) 13.sp else 14.sp, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                    color = if (on) scheme.onSurface else scheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Filled call to action with the GoVia gradient (iOS `PrimaryButtonStyle`). */
@Composable
fun GoPrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, icon: (@Composable () -> Unit)? = null) {
    Box(
        modifier.heightIn(min = 52.dp).clip(RoundedCornerShape(16.dp))
            .background(GoViaColors.Gradient, alpha = if (enabled) 1f else 0.35f)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            icon?.invoke()
            Text(text, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

/** Tinted secondary action (iOS `SoftButtonStyle`). */
@Composable
fun GoSoftButton(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    tint: Color = MaterialTheme.colorScheme.onSurface, icon: (@Composable () -> Unit)? = null,
) {
    Box(
        modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp)).background(tint.copy(alpha = if (enabled) 0.08f else 0.04f))
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            icon?.invoke()
            Text(text, color = tint.copy(alpha = if (enabled) 1f else 0.4f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Round white icon button floating over the map. */
@Composable
fun GoRoundButton(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier.size(48.dp), shape = CircleShape, color = MaterialTheme.colorScheme.surface,
        shadowElevation = 6.dp, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) { Box(Modifier.fillMaxSize().clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) { content() } }
}
