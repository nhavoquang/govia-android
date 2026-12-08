plugins { alias(libs.plugins.kotlin.jvm) }
kotlin { jvmToolchain(17) }
dependencies {
    api(project(":watch:api"))
    testImplementation(libs.kotlin.test)
    testImplementation(libs.coroutines.test)
}
tasks.test { useJUnitPlatform() }
