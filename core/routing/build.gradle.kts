plugins { alias(libs.plugins.kotlin.jvm) }
kotlin { jvmToolchain(17) }
dependencies {
    api(project(":core:model"))
    // HttpFetcher (one HTTP abstraction for every online service).
    api(project(":core:search"))
    api(libs.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.coroutines.test)
}
tasks.test { useJUnitPlatform() }
