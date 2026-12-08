import java.util.Properties

plugins {
    id("com.android.application") version "9.3.3"
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.21"
    id("com.google.devtools.ksp") version "2.3.7"
    id("com.google.dagger.hilt.android") version "2.59.2"
}

val local = Properties()
rootProject.file("local.properties").takeIf { it.isFile }?.inputStream()?.use(local::load)
fun config(name: String, fallback: String = ""): String = (providers.environmentVariable(name).orNull
    ?: local.getProperty(name, fallback)).also { require(it.none { c -> c in "\\\"\n\r" }) }

android {
    namespace = "mx.alertavecinal"
    compileSdk { version = release(36) { minorApiLevel = 1 } }
    defaultConfig {
        applicationId = "mx.alertavecinal"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
        listOf("SUPABASE_URL", "SUPABASE_KEY", "MAP_STYLE_URL").forEach {
            val fallback = if (it == "MAP_STYLE_URL") "https://tiles.openfreemap.org/styles/liberty" else ""
            buildConfigField("String", it, "\"${config(it, fallback)}\"")
        }
    }
    buildFeatures { compose = true; buildConfig = true }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.09.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.9.4")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("androidx.room:room-runtime:2.8.4")
    ksp("androidx.room:room-compiler:2.8.4")
    implementation("androidx.datastore:datastore-preferences:1.2.1")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("com.google.dagger:hilt-android:2.59.2")
    ksp("com.google.dagger:hilt-compiler:2.59.2")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.maplibre.gl:android-sdk:11.8.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
}
ksp { arg("room.schemaLocation", "$projectDir/schemas") }
