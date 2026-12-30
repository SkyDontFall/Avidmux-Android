// The protocol between ReelSeam and its add-ons. Both apps contain it.
plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "app.reelseam.addon"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    defaultConfig { minSdk = 29 }
    buildFeatures { aidl = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
