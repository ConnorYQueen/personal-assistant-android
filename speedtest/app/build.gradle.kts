import java.util.Properties

plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }

val signing = Properties().apply { File(System.getProperty("user.home"), ".config/york/signing.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }

android {
    namespace = "app.york.speedtest"
    compileSdk = 35
    defaultConfig { applicationId = "app.york.speedtest"; minSdk = 31; targetSdk = 35; versionCode = 2; versionName = "2"; ndk { abiFilters += "arm64-v8a" } }
    signingConfigs { if (signing.containsKey("storeFile")) create("york") { storeFile = file(signing.getProperty("storeFile")); storePassword = signing.getProperty("password"); keyAlias = "york"; keyPassword = signing.getProperty("password") } }
    buildTypes { release { isMinifyEnabled = false; signingConfig = signingConfigs.findByName("york") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
kotlin { jvmToolchain(17) }

dependencies {
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.21.0")
    testImplementation("junit:junit:4.13.2")
}
