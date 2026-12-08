package com.nhavo.govia.core.model

/** A searchable/saved place (port of iOS `Place`). */
data class Place(
    val id: String,
    val name: String,
    val address: String,
    val lat: Double,
    val lon: Double,
)
