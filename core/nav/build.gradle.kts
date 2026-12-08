plugins { alias(libs.plugins.kotlin.jvm) }
kotlin { jvmToolchain(17) }
dependencies {
    api(project(":core:model"))   // LatLon, RouteResult, RouteTurn, TravelMode
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.kotlin.test)
}
tasks.test { useJUnitPlatform() }
