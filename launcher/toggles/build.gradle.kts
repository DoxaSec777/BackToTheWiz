plugins { id("com.android.application") }

// Hilfs-App für die Schnelleinstellungen: Ziel-SDK 28, weil Android WLAN/Bluetooth nur noch für
// ältere Apps direkt schalten lässt (wie „Tasker Settings“). Keine Activity, nur ein geschützter Provider.
android {
    namespace = "de.oxa.touchwiz.toggles"
    compileSdk = 37
    defaultConfig {
        applicationId = "de.oxa.touchwiz.toggles"
        minSdk = 26
        @Suppress("ExpiredTargetSdkVersion")
        targetSdk = 28
        versionCode = 1
        versionName = "0.1.0"
    }
    buildTypes { release { isMinifyEnabled = false; signingConfig = signingConfigs.getByName("debug") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    lint { checkReleaseBuilds = false; disable += "ExpiredTargetSdkVersion" }
}
