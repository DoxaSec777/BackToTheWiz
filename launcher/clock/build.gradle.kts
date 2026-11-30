plugins { id("com.android.application") }
android {
    namespace = "de.oxa.touchwiz.clock"
    compileSdk = 37
    defaultConfig {
        applicationId = "de.oxa.touchwiz.clock"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "de.oxa.touchwiz.clock.ClockChecks"
    }
    buildTypes { release { isMinifyEnabled = false; signingConfig = signingConfigs.getByName("debug") } }
    sourceSets { getByName("main") { res.srcDir("src/tw/res"); assets.srcDir("src/tw/assets") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
