package com.nhavo.govia.android.map

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import com.nhavo.govia.core.model.Place
import com.nhavo.govia.core.model.RouteResult
import com.nhavo.govia.android.nav.NavFix
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.OnCameraTrackingChangedListener
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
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
        private const val ALT_SOURCE = "govia-alt"
        private const val ROUTE_SOURCE = "govia-route"
        private const val NAVPOS_SOURCE = "govia-navpos"
        private const val FOLLOW_ZOOM = 16.0
    }

    fun load(onReady: (Style) -> Unit) {
        map.uiSettings.isLogoEnabled = false
        map.uiSettings.isAttributionEnabled = true
        map.uiSettings.isCompassEnabled = true
        map.setStyle(Style.Builder().fromUri(STYLE_URL)) { st ->
            style = st
            VietnamSeaLabels.apply(st)
            // Routes under the pin: other routes (grey), chosen route (white casing + teal line), rider position.
            st.addSource(GeoJsonSource(ALT_SOURCE))
            st.addSource(GeoJsonSource(ROUTE_SOURCE))
            st.addSource(GeoJsonSource(NAVPOS_SOURCE))
            st.addLayer(
                LineLayer("govia-alt-line", ALT_SOURCE).withProperties(
                    PropertyFactory.lineColor(Color.rgb(0x9A, 0xA5, 0xB1)), PropertyFactory.lineWidth(6f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                ),
            )
            st.addLayer(
                LineLayer("govia-route-casing", ROUTE_SOURCE).withProperties(
                    PropertyFactory.lineColor(Color.WHITE), PropertyFactory.lineWidth(10f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                ),
            )
            st.addLayer(
                LineLayer("govia-route-line", ROUTE_SOURCE).withProperties(
                    PropertyFactory.lineColor(Color.rgb(0x16, 0xB3, 0x9A)), PropertyFactory.lineWidth(6f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                ),
            )
            st.addLayer(
                CircleLayer("govia-navpos-layer", NAVPOS_SOURCE).withProperties(
                    PropertyFactory.circleRadius(9f),
                    PropertyFactory.circleColor(Color.rgb(0x0B, 0x6E, 0x8C)),
                    PropertyFactory.circleStrokeColor(Color.WHITE),
                    PropertyFactory.circleStrokeWidth(3f),
                ),
            )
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

    // MARK: Routes and navigation

    private fun line(route: RouteResult): Feature =
        Feature.fromGeometry(LineString.fromLngLats(route.coordinates.map { Point.fromLngLat(it.lon, it.lat) }))

    /** Draws the routes ([selected] on top in teal, the others grey); an empty list clears them. */
    fun showRoutes(routes: List<RouteResult>, selected: Int) {
        val st = style ?: return
        val alt = routes.filterIndexed { i, _ -> i != selected }.map { line(it) }
        st.getSourceAs<GeoJsonSource>(ALT_SOURCE)?.setGeoJson(FeatureCollection.fromFeatures(alt))
        val main = routes.getOrNull(selected)
        st.getSourceAs<GeoJsonSource>(ROUTE_SOURCE)?.setGeoJson(
            FeatureCollection.fromFeatures(if (main != null) listOf(line(main)) else emptyList<Feature>()),
        )
    }

    /** Zooms so the whole route is visible above the route-choice card. */
    fun fitRoute(route: RouteResult, topPaddingPx: Int, bottomPaddingPx: Int) {
        if (route.coordinates.size < 2) return
        val b = LatLngBounds.Builder()
        route.coordinates.forEach { b.include(LatLng(it.lat, it.lon)) }
        // North up, flat: a tilted or turned camera puts the route off centre.
        val side = 80
        map.animateCamera(CameraUpdateFactory.newLatLngBounds(b.build(), 0.0, 0.0, side, topPaddingPx, side, bottomPaddingPx), 700)
    }

    private var wasNavigating = false

    /** Navigation mode: our own position dot replaces the blue puck (the simulator has no real GPS). */
    fun setNavigating(on: Boolean) {
        if (locationReady) map.locationComponent.isLocationComponentEnabled = !on
        val leaving = !on && wasNavigating
        wasNavigating = on
        // Only when navigation ends: flatten the camera. Doing it at every call cancelled the route fit of the
        // route choice (the camera stayed zoomed on the destination).
        if (leaving) {
            style?.getSourceAs<GeoJsonSource>(NAVPOS_SOURCE)?.setGeoJson(FeatureCollection.fromFeatures(emptyList<Feature>()))
            val cur = map.cameraPosition
            map.animateCamera(
                CameraUpdateFactory.newCameraPosition(
                    CameraPosition.Builder().target(cur.target).zoom(cur.zoom).tilt(0.0).bearing(0.0).build(),
                ),
                400,
            )
        }
    }

    /** Heading-up follow camera while navigating. */
    fun followNav(fix: NavFix) {
        style?.getSourceAs<GeoJsonSource>(NAVPOS_SOURCE)?.setGeoJson(Feature.fromGeometry(Point.fromLngLat(fix.lon, fix.lat)))
        val bearing = fix.bearing ?: map.cameraPosition.bearing
        map.animateCamera(
            CameraUpdateFactory.newCameraPosition(
                CameraPosition.Builder().target(LatLng(fix.lat, fix.lon)).zoom(17.0).tilt(45.0).bearing(bearing).build(),
            ),
            450,
        )
    }
}
