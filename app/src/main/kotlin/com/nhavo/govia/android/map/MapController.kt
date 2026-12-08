package com.nhavo.govia.android.map

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import com.nhavo.govia.core.model.Place
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.OnCameraTrackingChangedListener
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.Point

/** What the "locate" button does next (follow -> heading -> north-up, like the iOS button). */
enum class LocateMode { OFF, FOLLOW, HEADING, NORTH_UP }

/** Thin wrapper over [MapLibreMap]: style, location puck, locate cycle, selected-place pin. */
class MapController(private val map: MapLibreMap) {
    var style: Style? = null
        private set
    var locationReady = false
        private set

    /** Called when the user drags the map and tracking stops. */
    var onTrackingDismissed: (() -> Unit)? = null

    companion object {
        const val STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"
        private const val PIN_SOURCE = "govia-pin"
        private const val PIN_LAYER = "govia-pin-layer"
        private const val FOLLOW_ZOOM = 16.0
    }

    fun load(onReady: (Style) -> Unit) {
        map.uiSettings.isLogoEnabled = false
        map.uiSettings.isAttributionEnabled = true
        map.uiSettings.isCompassEnabled = true
        map.setStyle(Style.Builder().fromUri(STYLE_URL)) { st ->
            style = st
            VietnamSeaLabels.apply(st)
            st.addSource(GeoJsonSource(PIN_SOURCE))
            st.addLayer(
                CircleLayer(PIN_LAYER, PIN_SOURCE).withProperties(
                    PropertyFactory.circleRadius(9f),
                    PropertyFactory.circleColor(Color.rgb(0x16, 0xB3, 0x9A)),
                    PropertyFactory.circleStrokeColor(Color.WHITE),
                    PropertyFactory.circleStrokeWidth(3f),
                ),
            )
            onReady(st)
        }
    }

    fun moveTo(lat: Double, lon: Double, zoom: Double) {
        map.moveCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder().target(LatLng(lat, lon)).zoom(zoom).build()))
    }

    fun center(): LatLng? = map.cameraPosition.target

    /** Shows (or clears) the pin of the selected place and flies to it. */
    fun showPlace(place: Place?) {
        val src = style?.getSourceAs<GeoJsonSource>(PIN_SOURCE) ?: return
        if (place == null) {
            src.setGeoJson(org.maplibre.geojson.FeatureCollection.fromFeatures(emptyList<Feature>()))
            return
        }
        src.setGeoJson(Feature.fromGeometry(Point.fromLngLat(place.lon, place.lat)))
        map.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(place.lat, place.lon), 16.0), 700)
    }

    /** Turns the blue location puck on (needs the location permission). */
    @SuppressLint("MissingPermission")
    fun enableLocation(context: Context) {
        val st = style ?: return
        if (locationReady) return
        val lc = map.locationComponent
        lc.activateLocationComponent(
            LocationComponentActivationOptions.builder(context, st).useDefaultLocationEngine(true).build(),
        )
        lc.isLocationComponentEnabled = true
        lc.cameraMode = CameraMode.NONE
        lc.renderMode = RenderMode.COMPASS
        lc.addOnCameraTrackingChangedListener(object : OnCameraTrackingChangedListener {
            override fun onCameraTrackingDismissed() { onTrackingDismissed?.invoke() }
            override fun onCameraTrackingChanged(currentMode: Int) {}
        })
        locationReady = true
    }

    fun lastLocation(): Pair<Double, Double>? {
        if (!locationReady) return null
        return runCatching { map.locationComponent.lastKnownLocation }.getOrNull()?.let { it.latitude to it.longitude }
    }

    /** Applies a [LocateMode] to the camera. */
    @SuppressLint("MissingPermission")
    fun applyLocate(mode: LocateMode) {
        if (!locationReady) return
        val lc = map.locationComponent
        when (mode) {
            LocateMode.OFF -> lc.cameraMode = CameraMode.NONE
            LocateMode.FOLLOW -> {
                lc.cameraMode = CameraMode.TRACKING
                lc.zoomWhileTracking(FOLLOW_ZOOM)
            }
            LocateMode.HEADING -> {
                lc.cameraMode = CameraMode.TRACKING_COMPASS
                lc.zoomWhileTracking(FOLLOW_ZOOM)
            }
            LocateMode.NORTH_UP -> {
                lc.cameraMode = CameraMode.TRACKING
                map.animateCamera(CameraUpdateFactory.bearingTo(0.0), 400)
            }
        }
    }
}
