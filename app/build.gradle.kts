plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.nhavo.govia.android"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.nhavo.govia.android"
        minSdk = 23          // Wear Engine requirement
        targetSdk = 35
        versionCode = 1
        versionName = "0.2.0"
    }
    // fake: FakeWatchTransport (default, emulator, no keys). huawei: Wear Engine, filled in M5 after Huawei approves.
    flavorDimensions += "watch"
    productFlavors {
        create("fake") {
            dimension = "watch"
            isDefault = true
        }
        create("huawei") {
            dimension = "watch"
        }
    }
    buildTypes {
        release { isMinifyEnabled = false } // signing config added in M5/M7 (keystore stays off-repo)
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:search"))
    implementation(project(":core:nav"))
    implementation(project(":core:routing"))
    implementation(project(":core:watchproto"))
    implementation(project(":watch:api"))
    "fakeImplementation"(project(":watch:fake"))
    // "huaweiImplementation"(project(":watch:huawei")) comes in M5.
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.coroutines.android)
    implementation(libs.maplibre)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons.extended)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    testImplementation(libs.kotlin.test)
}
