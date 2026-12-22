plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "app.avidmuxport"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    ndkVersion = "30.0.16248370"

    defaultConfig {
        applicationId = "app.avidmuxport"
        minSdk = 29
        targetSdk = 37
        versionCode = 2
        versionName = "0.2.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += "arm64-v8a" }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { test ->
                // Holds the desktop build of the engine, made by engine/src/hostTest/run.sh library.
                val host = file("src/test/jniLibs")
                test.inputs.files(fileTree(host))
                test.systemProperty("host", host.path)
                test.systemProperty("clips", rootDir.resolve("testclips/out").path)
                // Where Windows looks for FFmpeg's libraries.
                val ffmpeg = host.resolve("path.txt").takeIf { it.exists() }?.readText()?.trim()
                val path = System.getenv().keys.firstOrNull { it.equals("path", true) }
                if (ffmpeg != null && path != null) test.environment(path, ffmpeg + File.pathSeparator + System.getenv(path))
                // Robolectric cannot load Android from a folder with a space in its path; this names another one.
                providers.systemProperty("maven.repo.local").orNull?.let { test.systemProperty("maven.repo.local", it) }
                test.maxHeapSize = "1g"
                test.maxParallelForks = 3
            }
        }
    }
}

dependencies {
    implementation(project(":engine"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.ui)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.core.ktx)
    implementation(libs.media3.exoplayer)
    implementation(libs.coroutines.android)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test)
    testImplementation(libs.media3.test)
    testImplementation(libs.espresso)
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.ext.junit)
}
