package com.nhavo.govia.android.map

import android.graphics.Color
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.maps.Style
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point

/**
 * Map labels for Vietnam's sea areas (port of iOS `VietnamSeaLabels`): hides the foreign names of the
 * Paracel / Spratly islands and the sea from the base map and draws the Vietnamese names instead.
 */
object VietnamSeaLabels {
    /** Names hidden on the base map's "place" and "water_name" labels. */
    val hiddenNames: List<String> = listOf(
        "Paracel Islands", "Spratly Islands", "South China Sea",
        "Xisha Islands", "Nansha Islands", "Xisha Qundao", "Nansha Qundao",
        "Xīshā Qúndǎo", "Nánshā Qúndǎo", "Nan Hai", "Nánhǎi", "Nanhai",
        "西沙群岛", "南沙群岛", "南海", "中国南海", "西沙群島", "南沙群島",
        "Quần đảo Hoàng Sa", "Quần đảo Trường Sa", "Biển Đông",
    )

    data class Label(val text: String, val lat: Double, val lon: Double)

    val labels: List<Label> = listOf(
        Label("Quần đảo Hoàng Sa (Việt Nam)", 16.5, 112.0),
        Label("Quần đảo Trường Sa (Việt Nam)", 9.8, 114.3),
        Label("Biển Đông", 13.5, 114.5),
    )

    val sourceLayers: Set<String> = setOf("place", "water_name")

    /** Name fields the base map may carry the foreign names in (same four as iOS). */
    private val nameFields = listOf("name", "name:en", "name_en", "name:latin")

    /** True for a feature whose name fields are NOT in [hiddenNames]. */
    private fun keepFilter(): Expression {
        val hits = ArrayList<Expression>()
        for (field in nameFields) for (n in hiddenNames) {
            hits.add(Expression.eq(Expression.get(field), Expression.literal(n)))
        }
        return Expression.not(Expression.any(*hits.toTypedArray()))
    }

    fun apply(style: Style) {
        for (layer in style.layers) {
            val symbols = layer as? SymbolLayer ?: continue
            val sourceLayer = symbols.sourceLayer
            if (sourceLayer !in sourceLayers) continue
            val existing = symbols.filter
            symbols.setFilter(if (existing != null) Expression.all(existing, keepFilter()) else keepFilter())
        }

        val features = labels.map {
            Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat)).also { f -> f.addStringProperty("t", it.text) }
        }
        style.addSource(GeoJsonSource("govia-vn-sea", FeatureCollection.fromFeatures(features)))
        val layer = SymbolLayer("govia-vn-sea-labels", "govia-vn-sea").withProperties(
            PropertyFactory.textField(Expression.get("t")),
            PropertyFactory.textFont(arrayOf("Noto Sans Italic")),
            PropertyFactory.textSize(13f),
            PropertyFactory.textColor(Color.rgb(74, 94, 145)),            // 0.29, 0.37, 0.57
            PropertyFactory.textHaloColor(Color.argb(178, 255, 255, 255)), // white at 0.7
            PropertyFactory.textHaloWidth(1.2f),
            PropertyFactory.textLetterSpacing(0.1f),
            PropertyFactory.textMaxWidth(9f),
            PropertyFactory.textAllowOverlap(true),
        )
        layer.minZoom = 3f
        style.addLayer(layer)
    }
}
