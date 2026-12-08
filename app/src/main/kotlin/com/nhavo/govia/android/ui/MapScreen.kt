package com.nhavo.govia.android.ui

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material3.Icon
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nhavo.govia.android.L
import com.nhavo.govia.android.MapViewModel
import com.nhavo.govia.android.map.LocateMode
import com.nhavo.govia.android.map.MapController
import com.nhavo.govia.core.search.GeoPoint
import org.maplibre.android.MapLibre
import org.maplibre.android.maps.MapView

/** Map tab: full-screen map, search on top, locate button, selected-place card at the bottom. */
@Composable
fun MapScreen(vm: MapViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember { MapLibre.getInstance(context); MapView(context) }
    var controller by remember { mutableStateOf<MapController?>(null) }
    var locate by remember { mutableStateOf(LocateMode.OFF) }
    val selected by vm.selected.collectAsState()

    fun hasPermission() = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.any { it }) {
            controller?.enableLocation(context)
            locate = LocateMode.FOLLOW
            controller?.applyLocate(LocateMode.FOLLOW)
        } else {
            Toast.makeText(context, L("Cần quyền vị trí để định vị.", "Location permission is needed to locate you."), Toast.LENGTH_SHORT).show()
        }
    }

    DisposableEffect(lifecycle, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_CREATE -> {
                    mapView.onCreate(null)
                    mapView.getMapAsync { map ->
                        val c = MapController(map)
                        c.onTrackingDismissed = { locate = LocateMode.OFF }
                        c.load {
                            controller = c
                            c.moveTo(MapViewModel.DEFAULT_START.lat, MapViewModel.DEFAULT_START.lon, 12.0)
                            if (hasPermission()) c.enableLocation(context)
                        }
                        map.addOnMapLongClickListener { point ->
                            vm.pickPoint(point.latitude, point.longitude)
                            true
                        }
                        map.addOnCameraIdleListener {
                            map.cameraPosition.target?.let { vm.mapCenter = GeoPoint(it.latitude, it.longitude) }
                            c.lastLocation()?.let { vm.userLocation = GeoPoint(it.first, it.second) }
                        }
                    }
                }
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                Lifecycle.Event.ON_DESTROY -> mapView.onDestroy()
                else -> {}
            }
        }
        lifecycle.addObserver(observer)
        // The map stays composed under the other tabs, so this only runs when the activity goes away.
        onDispose { lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(selected, controller) { controller?.showPlace(selected) }

    Box(modifier.fillMaxSize()) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())

        Box(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp)) {
            SearchOverlay(vm)
        }

        SmallFloatingActionButton(
            onClick = {
                val c = controller ?: return@SmallFloatingActionButton
                if (!hasPermission()) {
                    permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    return@SmallFloatingActionButton
                }
                c.enableLocation(context)
                // follow -> heading -> north-up -> follow ...
                locate = when (locate) {
                    LocateMode.OFF -> LocateMode.FOLLOW
                    LocateMode.FOLLOW -> LocateMode.HEADING
                    LocateMode.HEADING -> LocateMode.NORTH_UP
                    LocateMode.NORTH_UP -> LocateMode.FOLLOW
                }
                c.applyLocate(locate)
            },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 12.dp, bottom = if (selected != null) 190.dp else 16.dp),
        ) {
            Icon(
                when (locate) {
                    LocateMode.HEADING -> Icons.Filled.Explore
                    LocateMode.NORTH_UP -> Icons.Filled.Navigation
                    else -> Icons.Filled.MyLocation
                },
                contentDescription = L("Vị trí của tôi", "My location"),
            )
        }

        selected?.let { place ->
            PlaceCard(
                place = place, vm = vm,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(12.dp),
            )
        }
    }
}
