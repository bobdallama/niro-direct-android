plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
// Same public version names as iPhone; Android version codes always increase.
// Default to the beta developer build. Signed release builds explicitly select a channel.
val releaseChannel = providers.gradleProperty("niroChannel").orElse("beta").get()
require(releaseChannel in setOf("stable", "beta")) { "niroChannel must be stable or beta" }
val betaChannel = releaseChannel == "beta"
android {
    namespace = "io.github.bobdallama.nirodirect"
    compileSdk = 36
    defaultConfig {
        applicationId = "io.github.bobdallama.nirodirect"
        minSdk = 30 // Android 11, the first with one screen-lock prompt for fingerprint, face or PIN
        targetSdk = 36
        versionCode = if (betaChannel) 33 else 30
        versionName = if (betaChannel) "2.0-beta.4" else "1.8.1"
        buildConfigField("boolean", "BETA_FEATURES", betaChannel.toString())
    }
    // Early test versions are signed with the building computer's own test key, so there is no key to keep in this public repo.
    buildTypes { release { signingConfig = signingConfigs.getByName("debug") } }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    testOptions { unitTests { isIncludeAndroidResources = true } }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.04.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250107") // Android has this built in; plain Java tests do not
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation(platform("androidx.compose:compose-bom:2025.04.01"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
