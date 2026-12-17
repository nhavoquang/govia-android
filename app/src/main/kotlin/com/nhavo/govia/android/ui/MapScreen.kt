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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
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
import com.nhavo.govia.android.nav.NavEngine
import com.nhavo.govia.android.nav.NavPhase
import com.nhavo.govia.core.model.LatLon
import com.nhavo.govia.core.model.TravelMode
import com.nhavo.govia.core.search.GeoPoint
import org.maplibre.android.MapLibre
import org.maplibre.android.maps.MapView

/** Map tab: full-screen map, search on top, locate button, selected-place card at the bottom. */
@Composable
fun MapScreen(vm: MapViewModel, modifier: Modifier = Modifier, bottomInset: Dp = 0.dp, recenter: Int = 0) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember { MapLibre.getInstance(context); MapView(context) }
    var controller by remember { mutableStateOf<MapController?>(null) }
    var locate by remember { mutableStateOf(LocateMode.OFF) }
    val selected by vm.selected.collectAsState()
    val engine = remember { NavEngine.get(context) }
    val nav by engine.state.collectAsState()
    val fix by engine.fix.collectAsState()
    val navigating = nav.phase == NavPhase.NAVIGATING

    fun hasPermission() = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    var pendingStart by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.any { it }) {
            controller?.enableLocation(context)
            val start = pendingStart
            pendingStart = false
            if (start) {
                engine.start(false)   // the Start button asked for GPS: go on now that it is allowed
            } else {
                locate = LocateMode.FOLLOW
                controller?.applyLocate(LocateMode.FOLLOW)
            }
        } else {
            pendingStart = false
            Toast.makeText(context, L("Cần quyền vị trí để định vị.", "Location permission is needed to locate you."), Toast.LENGTH_SHORT).show()
        }
    }

    // Android 13+: ask once so the guidance notification can show (navigation works without it).
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    fun requestNotificationPermission() {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    /** Route button of the place card: plan from where you are. */
    fun planRoute(mode: TravelMode) {
        val place = selected ?: return
        val from = engine.lastKnown() ?: vm.userLocation?.let { LatLon(it.lat, it.lon) }
        if (from == null) {
            if (!hasPermission()) {
                permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            } else {
                Toast.makeText(context, L("Chưa có vị trí của bạn, thử lại sau vài giây.", "Your location is not available yet, try again in a few seconds."), Toast.LENGTH_SHORT).show()
            }
            return
        }
        engine.plan(place, from, mode)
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

    // Fly to a chosen place only while no route is shown: once the routes are there, the camera shows the whole route
    // (a late fly-to here zoomed into the destination and left the route under the route card).
    LaunchedEffect(selected, controller) { if (nav.phase == NavPhase.IDLE) controller?.showPlace(selected) }

    // Tapping the Map tab: fly to where you are (only while nothing is chosen, so a route or place is not lost).
    LaunchedEffect(recenter, controller) {
        val c = controller ?: return@LaunchedEffect
        if (recenter == 0 || !hasPermission()) return@LaunchedEffect
        // Navigating: back to the navigation camera at once (otherwise it only moves with the next GPS fix).
        if (navigating) { engine.fix.value?.let { c.followNav(it) }; return@LaunchedEffect }
        if (nav.phase != NavPhase.IDLE || selected != null) return@LaunchedEffect
        c.enableLocation(context)
        locate = LocateMode.FOLLOW
        c.applyLocate(LocateMode.FOLLOW)
    }

    // Routes on the map; fit the camera when the choice list appears (and again when the routes arrive).
    val density = LocalDensity.current
    LaunchedEffect(nav.routes, nav.selected, controller) { controller?.showRoutes(nav.routes, nav.selected) }
    LaunchedEffect(nav.phase, nav.routes, controller) {
        val c = controller ?: return@LaunchedEffect
        c.setNavigating(nav.phase == NavPhase.NAVIGATING)
        if (nav.phase == NavPhase.CHOOSING) {
            c.showPlace(null)
            // Following the location would pull the camera away from the route at once.
            locate = LocateMode.OFF
            c.applyLocate(LocateMode.OFF)
            // Leave room for the route card and the tab bar below, the status bar above.
            val bottom = with(density) { (bottomInset + 300.dp).roundToPx() }
            val top = with(density) { 90.dp.roundToPx() }
            nav.route?.let { c.fitRoute(it, topPaddingPx = top, bottomPaddingPx = bottom) }
        }
        if (nav.phase == NavPhase.IDLE) c.showPlace(selected)
    }
    LaunchedEffect(fix, navigating) { if (navigating) fix?.let { controller?.followNav(it) } }

    Box(modifier.fillMaxSize()) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())

        if (nav.phase == NavPhase.IDLE) {
            Box(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp)) {
                SearchOverlay(vm)
            }
        }

        NavOverlay(
            engine = engine, bottomInset = bottomInset,
            onStart = { simulate ->
                requestNotificationPermission()
                if (!simulate && !hasPermission()) {
                    pendingStart = true
                    permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                } else {
                    engine.start(simulate)
                }
            },
        )

        if (nav.phase == NavPhase.IDLE) GoRoundButton(
            onClick = {
                val c = controller ?: return@GoRoundButton
                if (!hasPermission()) {
                    permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    return@GoRoundButton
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
                .padding(end = 16.dp, bottom = bottomInset + (if (selected != null) 236.dp else 12.dp)),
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

        if (nav.phase == NavPhase.IDLE) selected?.let { place ->
            PlaceCard(
                place = place, vm = vm, onRoute = ::planRoute,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(start = 12.dp, end = 12.dp, bottom = bottomInset + 4.dp),
            )
        }
    }
}
