plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "app.avidmuxport.engine"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    ndkVersion = "30.0.16248370"

    defaultConfig {
        minSdk = 29
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            // Optimized in debug builds too: some jobs take up to 72% less time on the phone (docs/design-decisions.md, 4).
            cmake { arguments += listOf("-DANDROID_STL=c++_static", "-DCMAKE_BUILD_TYPE=RelWithDebInfo") }
        }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "4.1.2"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

val checkFfmpeg = tasks.register("checkFfmpeg") {
    val lib = file("src/main/jniLibs/arm64-v8a/libavcodec.so")
    val header = file("ffmpeg/out/include/libavcodec/avcodec.h")
    doLast {
        check(lib.exists() && header.exists()) {
            "FFmpeg has not been built. Run engine/ffmpeg/build.sh first (see engine/ffmpeg/README.md)."
        }
    }
}
tasks.named("preBuild") { dependsOn(checkFfmpeg) }

dependencies {
    implementation(libs.coroutines.android)
    testImplementation(libs.junit)
    testImplementation(libs.json) // Android's own exists only on phones
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.ext.junit)
}
