plugins { alias(libs.plugins.kotlin.jvm) }
kotlin { jvmToolchain(17) }
dependencies {
    api(project(":core:model"))
    api(libs.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.sqlite.jdbc)
    testImplementation(libs.coroutines.test)
}
tasks.test { useJUnitPlatform() }
