package com.nhavo.govia.core.model

import java.util.UUID

/** A searchable/saved place (port of iOS `Place`): [detail] is the address line under the name. */
data class Place(
    val name: String,
    val detail: String,
    val lat: Double,
    val lon: Double,
    val id: String = UUID.randomUUID().toString(),
)
