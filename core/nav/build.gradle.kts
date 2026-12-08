plugins { alias(libs.plugins.kotlin.jvm) }
kotlin { jvmToolchain(17) }
dependencies {
    api(project(":core:model"))
    // WatchRoute + snapPoint/speedLimitInfo: the phone HUD measures progress on the route the watch draws.
    api(project(":core:watchproto"))
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.kotlin.test)
    // Real OSRM routes for the golden drives (RoutingService itself is proven against iOS in core:routing).
    testImplementation(project(":core:routing"))
}
tasks.test { useJUnitPlatform() }
