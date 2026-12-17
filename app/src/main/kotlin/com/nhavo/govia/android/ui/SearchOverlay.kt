package com.nhavo.govia.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nhavo.govia.android.L
import com.nhavo.govia.android.MapViewModel
import com.nhavo.govia.core.model.Place

/** Search box, suggestions / recents list and the Home-Work-favourites chips (top of the Map tab). */
@Composable
fun SearchOverlay(vm: MapViewModel) {
    val query by vm.query.collectAsState()
    val suggestions by vm.suggestions.collectAsState()
    val busy by vm.busy.collectAsState()
    val message by vm.message.collectAsState()
    val saved by vm.saved.collectAsState()
    val recents by vm.recents.collectAsState()
    val selected by vm.selected.collectAsState()
    val clipboard by vm.clipboardOffer.collectAsState()
    val focus = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GoCard(shape = RoundedCornerShape(28.dp)) {
            TextField(
                value = query,
                onValueChange = vm::setQuery,
                modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
                singleLine = true,
                placeholder = { Text(L("Tìm địa điểm hoặc dán link Google Maps", "Search a place or paste a Google Maps link")) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    when {
                        busy -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        query.isNotEmpty() || selected != null -> IconButton(onClick = { vm.clearSelection(); vm.setQuery("") }) {
                            Icon(Icons.Filled.Close, contentDescription = L("Xoá", "Clear"))
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus(); vm.submit() }),
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                    unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                    focusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                    unfocusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                ),
            )
        }

        clipboard?.let { text ->
            // "Search what you copied?" after copying a Google Maps link / Plus Code / coordinates.
            GoCard(shape = RoundedCornerShape(20.dp)) { Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                    Text(L("Tìm địa điểm vừa chép?", "Search the place you copied?"), style = MaterialTheme.typography.bodyMedium)
                    Text(text.replace('\n', ' '), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                androidx.compose.material3.TextButton(onClick = { focus.clearFocus(); vm.acceptClipboard() }) { Text(L("Tìm", "Search")) }
                IconButton(onClick = vm::dismissClipboard) { Icon(Icons.Filled.Close, contentDescription = L("Đóng", "Dismiss")) }
            } }
        }

        message?.let { text ->
            GoCard(shape = RoundedCornerShape(20.dp)) { Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                IconButton(onClick = vm::dismissMessage) { Icon(Icons.Filled.Close, contentDescription = L("Đóng", "Dismiss")) }
            } }
        }

        when {
            suggestions.isNotEmpty() -> PlaceList(suggestions, onPick = { focus.clearFocus(); vm.pick(it) })
            focused && query.isBlank() && recents.items.isNotEmpty() -> RecentList(vm)
            selected == null && query.isBlank() -> ShortcutBar(vm)
        }
    }
}

@Composable
private fun PlaceList(places: List<Place>, onPick: (Place) -> Unit) {
    GoCard(shape = RoundedCornerShape(24.dp)) {
        LazyColumn(Modifier.heightIn(max = 320.dp)) {
            items(places, key = { it.id }) { p ->
                Column(Modifier.fillMaxWidth().clickable { onPick(p) }.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Text(p.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (p.detail.isNotEmpty()) {
                        Text(p.detail, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

@Composable
private fun RecentList(vm: MapViewModel) {
    val recents by vm.recents.collectAsState()
    val focus = LocalFocusManager.current
    GoCard(shape = RoundedCornerShape(24.dp)) {
        LazyColumn(Modifier.heightIn(max = 320.dp)) {
            items(recents.items, key = { it.id }) { r ->
                Row(Modifier.fillMaxWidth().clickable { focus.clearFocus(); vm.pick(r.toPlace()) }.padding(start = 16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.History, contentDescription = null, Modifier.size(20.dp))
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text(r.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (r.detail.isNotEmpty()) Text(r.detail, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { vm.removeRecent(r.id) }) { Icon(Icons.Filled.Close, contentDescription = L("Xoá", "Remove")) }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

/** One-tap Home, Work and favourites under the search box (iOS `FavoriteShortcutBar`). */
@Composable
private fun ShortcutBar(vm: MapViewModel) {
    val saved by vm.saved.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    fun hint(label: String) = android.widget.Toast.makeText(
        context,
        L("Chọn một địa điểm rồi lưu làm $label.", "Pick a place, then save it as $label."),
        android.widget.Toast.LENGTH_LONG,
    ).show()

    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            ShortcutChip(Icons.Filled.Home, vm.homeLabel(), onClick = { saved.home?.let(vm::pickSaved) ?: hint(vm.homeLabel()) })
        }
        item {
            ShortcutChip(Icons.Filled.Work, vm.workLabel(), onClick = { saved.work?.let(vm::pickSaved) ?: hint(vm.workLabel()) })
        }
        items(saved.favorites, key = { it.id }) { f ->
            ShortcutChip(Icons.Filled.Star, f.name, onClick = { vm.pickSaved(f) })
        }
    }
}

@Composable
private fun ShortcutChip(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    GoCard(shape = RoundedCornerShape(50), onClick = onClick) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(icon, contentDescription = null, Modifier.size(18.dp), tint = GoViaColors.Teal)
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
