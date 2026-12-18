plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.nhavo.govia.android"
    compileSdk = 36      // valhalla-mobile 0.6.6 needs it (minCompileSdk=36)
    defaultConfig {
        applicationId = "com.nhavo.govia.android"
        minSdk = 24          // Play automatic protection needs 24 (Wear Engine needs 23)
        targetSdk = 36
        // CI release sets GOVIA_VERSION_CODE (must be higher than the last bundle on Play); local builds use 4.
        versionCode = System.getenv("GOVIA_VERSION_CODE")?.toIntOrNull() ?: 4
        versionName = "1.0.0"
        // Valhalla's native library is ~130 MB per CPU type: ship arm64 only (every phone the watch pairs with).
        ndk { abiFilters += "arm64-v8a" }
    }
    // Compress native libraries in the APK (Valhalla is large uncompressed).
    packaging { jniLibs.useLegacyPackaging = true }
    // fake: FakeWatchTransport (default, emulator, no keys). huawei: Wear Engine, filled in M5 after Huawei approves.
    flavorDimensions += "watch"
    productFlavors {
        create("fake") {
            dimension = "watch"
            isDefault = true
        }
        create("huawei") {
            dimension = "watch"
            // Watch app signing fingerprint: from -PwatchFingerprint=... or env WATCH_FINGERPRINT (CI secret). Never in the repo.
            val fp = (project.findProperty("watchFingerprint") as String?) ?: System.getenv("WATCH_FINGERPRINT") ?: ""
            buildConfigField("String", "WATCH_FINGERPRINT", "\"$fp\"")
        }
    }
    // Upload-key signing for the Play bundle. Keystore path/passwords come from env vars only (never in the repo);
    // without them the release build stays unsigned.
    val ksPath = System.getenv("GOVIA_KEYSTORE")
    if (ksPath != null) {
        signingConfigs {
            create("release") {
                storeFile = file(ksPath)
                storePassword = System.getenv("GOVIA_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("GOVIA_KEY_ALIAS") ?: "govia"
                keyPassword = System.getenv("GOVIA_KEY_PASSWORD") ?: System.getenv("GOVIA_KEYSTORE_PASSWORD")
            }
        }
    }
    buildTypes {
        debug {
            // Debug builds also use the release .jks when provided, so the SHA-256 matches Wear Engine registration.
            if (ksPath != null) signingConfig = signingConfigs.getByName("release")
        }
        release {
            isMinifyEnabled = false
            if (ksPath != null) signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:search"))
    implementation(project(":core:nav"))
    implementation(project(":core:routing"))
    implementation(project(":core:watchproto"))
    implementation(project(":watch:api"))
    "fakeImplementation"(project(":watch:fake"))
    "huaweiImplementation"(project(":watch:wear"))
    "huaweiImplementation"("com.huawei.hms:wearengine:5.0.1.302")
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.coroutines.android)
    implementation(libs.maplibre)
    implementation(libs.valhalla.mobile)
    implementation(libs.valhalla.models.config)
    implementation(libs.play.billing)
    implementation(libs.androidx.sqlite.bundled)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons.extended)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    testImplementation(libs.kotlin.test)
}
