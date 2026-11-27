import groovy.json.JsonSlurper
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
  id("com.android.application")
  id("org.jetbrains.kotlin.android")
  id("org.jetbrains.kotlin.plugin.compose")
}

// The watch app's version is the phone app's (app.json), so one tag vX.Y.Z covers both.
// versionCode is the phone's plus 1,000,000: a store would need the two to differ.
val expoConfig = (JsonSlurper().parse(rootProject.file("../app.json")) as Map<*, *>)["expo"] as Map<*, *>
val appVersion = expoConfig["version"] as String
val phoneVersionCode = ((expoConfig["android"] as Map<*, *>)["versionCode"] as Number).toInt()

// The Data Layer only connects apps with the same package AND signing key, so release
// builds are signed with the phone app's key (EAS's keystore; see docs/wear-os.md).
// Without it (a test build), the debug key is used: it runs, but won't talk to the
// released phone app.
val keystorePath: String? = System.getenv("SPOTTER_KEYSTORE")
val hasReleaseKey = keystorePath != null && file(keystorePath).exists()

android {
  namespace = "com.yeager.spotter.wear"
  compileSdk = 37

  defaultConfig {
    applicationId = "com.yeager.spotter"
    minSdk = 30 // Wear OS 3
    targetSdk = 36
    versionCode = 1_000_000 + phoneVersionCode
    versionName = appVersion
  }

  signingConfigs {
    if (hasReleaseKey) {
      create("release") {
        storeFile = file(keystorePath!!)
        storePassword = System.getenv("SPOTTER_KEYSTORE_PASSWORD")
        keyAlias = System.getenv("SPOTTER_KEY_ALIAS")
        keyPassword = System.getenv("SPOTTER_KEY_PASSWORD")
      }
    }
  }

  buildTypes {
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfig = if (hasReleaseKey) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }

  buildFeatures {
    compose = true
  }
}

kotlin {
  compilerOptions {
    jvmTarget.set(JvmTarget.JVM_17)
  }
}

dependencies {
  // Compose 1.10, the line Wear Compose 1.7 is built on (newer needs compileSdk 37.1).
  val composeBom = platform("androidx.compose:compose-bom:2026.03.00")
  implementation(composeBom)
  implementation("androidx.compose.ui:ui")
  implementation("androidx.compose.ui:ui-tooling-preview")
  implementation("androidx.activity:activity-compose:1.13.0")
  implementation("androidx.core:core-ktx:1.19.1")
  implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
  implementation("androidx.lifecycle:lifecycle-service:2.11.1")
  // Play services brings an old Fragment; the permission request needs 1.3 or newer.
  implementation("androidx.fragment:fragment:1.8.9")

  // Compose for Wear OS.
  implementation("androidx.wear.compose:compose-material:1.7.2")
  implementation("androidx.wear.compose:compose-foundation:1.7.2")
  implementation("androidx.wear.compose:compose-navigation:1.7.2")

  // Data Layer (phone ↔ watch), Health Services (heart rate), Ongoing Activity, Tile.
  implementation("com.google.android.gms:play-services-wearable:19.0.0")
  implementation("androidx.health:health-services-client:1.1.0")
  implementation("androidx.wear:wear-ongoing:1.1.0")
  implementation("androidx.wear.tiles:tiles:1.6.2")
  implementation("androidx.wear.protolayout:protolayout:1.4.2")
  implementation("androidx.wear.protolayout:protolayout-expression:1.4.2")

  implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
  implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.11.0")
  implementation("org.jetbrains.kotlinx:kotlinx-coroutines-guava:1.11.0")

  testImplementation("junit:junit:4.13.2")
  // org.json is part of Android; unit tests run on a plain JVM, so they get the real one.
  testImplementation("org.json:json:20250517")
}
