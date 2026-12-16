package com.nhavo.govia.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.TwoWheeler
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nhavo.govia.android.L
import com.nhavo.govia.android.MapViewModel
import com.nhavo.govia.core.model.Place
import com.nhavo.govia.core.model.TravelMode

/**
 * The chosen place, kept short: name with favourite / Home / Work / close icons, what the watch shows (same quick row
 * as the route card), then the two route buttons (moto / car).
 */
@Composable
fun PlaceCard(place: Place, vm: MapViewModel, onRoute: (TravelMode) -> Unit, modifier: Modifier = Modifier) {
    val saved by vm.saved.collectAsState()
    val isFavorite = saved.isSavedFavorite(place.lat, place.lon)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    GoCard(modifier) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(place.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (place.detail.isNotEmpty()) {
                        Text(place.detail, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, color = muted)
                    }
                }
                IconButton(onClick = { vm.toggleFavorite(place) }, modifier = Modifier.size(40.dp)) {
                    Icon(
                        if (isFavorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                        contentDescription = if (isFavorite) L("Bỏ yêu thích", "Remove favourite") else L("Lưu yêu thích", "Save as favourite"),
                        tint = if (isFavorite) GoViaColors.Warn else muted,
                    )
                }
                IconButton(onClick = { vm.setHome(place) }, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Filled.Home, contentDescription = L("Đặt làm Nhà", "Set as Home"), tint = muted)
                }
                IconButton(onClick = { vm.setWork(place) }, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Filled.Work, contentDescription = L("Đặt làm Công ty", "Set as Work"), tint = muted)
                }
                IconButton(onClick = vm::clearSelection, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = L("Đóng", "Close"), tint = muted)
                }
            }
            WatchModeQuickRow()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GoPrimaryButton(
                    L("Xe máy", "Motorbike"), onClick = { onRoute(TravelMode.MOTO) }, modifier = Modifier.weight(1f),
                    icon = { Icon(Icons.Filled.TwoWheeler, contentDescription = null, Modifier.size(20.dp), tint = Color.White) },
                )
                GoSoftButton(
                    L("Ô tô", "Car"), onClick = { onRoute(TravelMode.CAR) }, modifier = Modifier.weight(1f), tint = GoViaColors.Deep,
                    icon = { Icon(Icons.Filled.DirectionsCar, contentDescription = null, Modifier.size(20.dp), tint = GoViaColors.Deep) },
                )
            }
        }
    }
}
