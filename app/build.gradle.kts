import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}
val keys = Properties().apply {
    val f = file(System.getenv("CREUZA_KEYSTORE_PROPERTIES") ?: "${rootDir}/keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
android {
    namespace = "it.creuza.app"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "it.creuza.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        buildConfigField("String", "REPO", "\"nicoborghi/creuza-map\"")
    }
    signingConfigs {
        if (keys.isNotEmpty()) create("release") {
            storeFile = file(keys.getProperty("storeFile")); storePassword = keys.getProperty("storePassword")
            keyAlias = keys.getProperty("keyAlias"); keyPassword = keys.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    // -PbundleMap=<cartella>: include il pacchetto mappa nell'APK (solo per le prove)
    (project.findProperty("bundleMap") as String?)?.let { sourceSets["main"].assets.srcDir(it) }
    androidResources { noCompress += listOf("pmtiles", "graph", "dem") }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    testOptions { unitTests { isIncludeAndroidResources = true; all { it.maxParallelForks = 4; it.maxHeapSize = "2g" } } }
    lint { abortOnError = true; checkReleaseBuilds = false; checkDependencies = true; disable += setOf("MissingTranslation") }
}
dependencies {
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.exifinterface:exifinterface:1.4.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.maplibre.gl:android-sdk:13.8.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("androidx.test:core:1.7.0")
}
