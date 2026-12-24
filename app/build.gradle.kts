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
        versionCode = 6
        versionName = "0.4.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += "arm64-v8a" }
    }
    buildTypes {
        debug {
            // An app of its own beside the shipping one, with a name and icon color from src/debug, so that tests never touch the user's edits.
            applicationIdSuffix = ".debug"
        }
        release {
            // tools/release.py signs it, so that no key or password is ever needed here.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // A copy with another ID, for testclips/shipping_tests.py.
            if (providers.gradleProperty("checkId").isPresent) applicationIdSuffix = ".check"
        }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // A test of finished APKs, which only tools/release.py has.
    val keyChange = providers.gradleProperty("keyChange")
    if (keyChange.isPresent) sourceSets.getByName("test").kotlin.directories += "src/releaseTest/java"
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { test ->
                // Holds the desktop build of the engine, made by engine/src/hostTest/run.sh library.
                val host = file("src/test/jniLibs")
                test.inputs.files(fileTree(host))
                test.systemProperty("host", host.path)
                keyChange.orNull?.let { test.systemProperty("keyChange", it) }
                test.systemProperty("clips", rootDir.resolve("testclips/out").path)
                // -PrequireHostTests: fail instead of skipping if one of these is missing or older than its source.
                test.systemProperty("requireHostTests", providers.gradleProperty("requireHostTests").isPresent)
                // Where Windows looks for FFmpeg's libraries.
                val ffmpeg = host.resolve("path.txt").takeIf { it.exists() }?.readText()?.trim()
                val path = System.getenv().keys.firstOrNull { it.equals("path", true) }
                if (ffmpeg != null && path != null) test.environment(path, ffmpeg + File.pathSeparator + System.getenv(path))
                // Robolectric keeps Android in the user's folder, but cannot load it if that has a space in its name.
                // Windows has a second name without spaces for the same folder.
                val home = System.getProperty("user.home")
                if (" " in home && System.getProperty("os.name").startsWith("Windows")) {
                    val short = providers.exec {
                        workingDir(home)
                        commandLine("cmd", "/d", "/c", "for %I in (.) do @echo %~fsI")
                    }.standardOutput.asText.get().trim()
                    if (" " in short) logger.warn("Windows has no name without spaces for $home, so the app's desktop tests will fail.")
                    test.systemProperty("user.home", short)
                }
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
