plugins {
    id("com.android.application")
}

android {
    namespace = "de.oxa.touchwiz"
    compileSdk = 37

    defaultConfig {
        applicationId = "de.oxa.touchwiz.launcher"
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "0.2.0"
        testInstrumentationRunner = "de.oxa.touchwiz.StatusBarChecks"

        // Pixel 9 Pro XL = arm64-v8a; x86_64 für den Emulator-Test.
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    // S3-Grafiken, Schriften und Symbolzuordnung erzeugt tools/tw-assets aus der Firmware
    // (git-ignoriert, nur private Nutzung); TwAssets.kt landet in src/main/java/.../theme.
    sourceSets {
        getByName("main") {
            res.srcDir("src/tw/res")
            assets.srcDir("src/tw/assets")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
