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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nhavo.govia.android.L
import com.nhavo.govia.android.MapViewModel
import com.nhavo.govia.core.model.Place
import com.nhavo.govia.core.model.TravelMode

/** The chosen place: name, address, route buttons (moto / car), save as favourite / Home / Work. */
@Composable
fun PlaceCard(place: Place, vm: MapViewModel, onRoute: (TravelMode) -> Unit, modifier: Modifier = Modifier) {
    val saved by vm.saved.collectAsState()
    val isFavorite = saved.isSavedFavorite(place.lat, place.lon)
    Card(modifier) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(place.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (place.detail.isNotEmpty()) {
                        Text(place.detail, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                IconButton(onClick = { vm.toggleFavorite(place) }) {
                    Icon(
                        if (isFavorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                        contentDescription = if (isFavorite) L("Bỏ yêu thích", "Remove favourite") else L("Lưu yêu thích", "Save as favourite"),
                        tint = if (isFavorite) GoViaColors.Teal else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = vm::clearSelection) {
                    Icon(Icons.Filled.Close, contentDescription = L("Đóng", "Close"))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onRoute(TravelMode.MOTO) }, Modifier.weight(1f)) {
                    Icon(Icons.Filled.TwoWheeler, contentDescription = null, Modifier.size(18.dp))
                    Text(L("  Xe máy", "  Motorbike"))
                }
                Button(onClick = { onRoute(TravelMode.CAR) }, Modifier.weight(1f)) {
                    Icon(Icons.Filled.DirectionsCar, contentDescription = null, Modifier.size(18.dp))
                    Text(L("  Ô tô", "  Car"))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.setHome(place) }) {
                    Icon(Icons.Filled.Home, contentDescription = null, Modifier.size(18.dp))
                    Text(L("  Đặt làm Nhà", "  Set as Home"))
                }
                OutlinedButton(onClick = { vm.setWork(place) }) {
                    Icon(Icons.Filled.Work, contentDescription = null, Modifier.size(18.dp))
                    Text(L("  Đặt làm Công ty", "  Set as Work"))
                }
            }
        }
    }
}
