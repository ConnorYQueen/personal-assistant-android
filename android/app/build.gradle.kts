import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val signing = Properties().apply {
    val file = File(System.getProperty("user.home"), ".config/york/signing.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

android {
    namespace = "app.york"
    compileSdk = 35
    defaultConfig {
        applicationId = "app.york"
        minSdk = 31
        targetSdk = 35
        versionCode = 17
        versionName = "0.11.0"
        ndk { abiFilters += "arm64-v8a" }
    }
    signingConfigs {
        if (signing.containsKey("storeFile")) create("york") {
            storeFile = file(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("password")
            keyAlias = "york"
            keyPassword = signing.getProperty("password")
        }
    }
    buildTypes { release { isMinifyEnabled = false; signingConfig = signingConfigs.findByName("york") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    // The voices are read straight from the app, so they must not be squeezed.
    androidResources { noCompress += listOf("onnx", "bin") }
    packaging { dex { useLegacyPackaging = true }; resources { excludes += listOf("META-INF/{LICENSE,NOTICE,DEPENDENCIES,INDEX.LIST}*", "META-INF/*.kotlin_module", "META-INF/versions/**") } }
    testOptions { unitTests { isIncludeAndroidResources = true; all { it.maxParallelForks = 2; it.systemProperty("jna.library.path", File(System.getProperty("user.home"), "android-tools/vosk/desktop").path) } } }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.21.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.anthropic:anthropic-java:3.27.0")
    // The kit asks for 1.62.0, which has a known flaw (GHSA-ccrj-gw8r-854m).
    constraints { listOf("api", "context", "common").forEach { implementation("io.opentelemetry:opentelemetry-$it:1.67.0") } }
    implementation(files("libs/sherpa-onnx-2.0.4.aar"))
    implementation("com.alphacephei:vosk-android:0.3.75")
    testImplementation("net.java.dev.jna:jna:5.18.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.json:json:20240303")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
