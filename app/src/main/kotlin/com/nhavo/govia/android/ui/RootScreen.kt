package com.nhavo.govia.android.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.nhavo.govia.android.L
import com.nhavo.govia.android.MapViewModel

enum class AppTab { MAP, WATCH, SETTINGS }

/** Three tabs like iOS (Đồng hồ / Bản đồ / Cài đặt). The map stays alive under the other two. */
@Composable
fun RootScreen(vm: MapViewModel) {
    var tab by rememberSaveable { mutableStateOf(AppTab.MAP) }
    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == AppTab.WATCH, onClick = { tab = AppTab.WATCH },
                    icon = { Icon(Icons.Filled.Watch, contentDescription = null) }, label = { Text(L("Đồng hồ", "Watch")) },
                )
                NavigationBarItem(
                    selected = tab == AppTab.MAP, onClick = { tab = AppTab.MAP },
                    icon = { Icon(Icons.Filled.Map, contentDescription = null) }, label = { Text(L("Bản đồ", "Map")) },
                )
                NavigationBarItem(
                    selected = tab == AppTab.SETTINGS, onClick = { tab = AppTab.SETTINGS },
                    icon = { Icon(Icons.Filled.Settings, contentDescription = null) }, label = { Text(L("Cài đặt", "Settings")) },
                )
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            MapScreen(vm)
            if (tab != AppTab.MAP) {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            if (tab == AppTab.WATCH) L("Đồng hồ: sắp có (M4)", "Watch: coming soon (M4)")
                            else L("Cài đặt: sắp có (M4)", "Settings: coming soon (M4)"),
                        )
                    }
                }
            }
        }
    }
}
