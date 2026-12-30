// The captions add-on: an app of its own with the speech engine and its model.
plugins {
    alias(libs.plugins.android.application)
}

// The add-on for the copy of ReelSeam that -PcheckId makes (app/build.gradle.kts).
val testCopy = providers.gradleProperty("checkId").isPresent

android {
    namespace = "app.reelseam.captions"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    ndkVersion = "30.0.16248370"

    defaultConfig {
        applicationId = "app.reelseam.captions"
        minSdk = 29
        targetSdk = 37
        versionCode = 1
        versionName = "1.0.0"
        manifestPlaceholders["mainApp"] = if (testCopy) "app.reelseam.check" else "app.reelseam"
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake { arguments += listOf("-DANDROID_STL=c++_shared", "-DCMAKE_BUILD_TYPE=Release") }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        if (testCopy) configureEach { applicationIdSuffix = ".check" }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "4.1.2"
        }
    }
    sourceSets.getByName("main").assets.directories += "out/models"
    // The service reads the model where it lies in the APK.
    androidResources { noCompress += "bin" }
    // The engine looks for the libraries for each kind of processor in a folder, so Android has to unpack them.
    packaging {
        jniLibs.useLegacyPackaging = true
        // Another engine that whisper.cpp builds too.
        jniLibs.excludes += "**/libparakeet.so"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions.unitTests.all { test ->
        // Holds the desktop build, made by captions/src/hostTest/run.sh.
        val host = file("src/test/jniLibs")
        test.inputs.files(fileTree(host), fileTree("out/models"))
        test.systemProperty("host", host.path)
        test.systemProperty("models", file("out/models").path)
        test.systemProperty("clips", rootDir.resolve("testclips/out").path)
        test.systemProperty("requireHostTests", providers.gradleProperty("requireHostTests").isPresent)
    }
}

val checkEngine = tasks.register("checkEngine") {
    val wanted = listOf(file("out/whisper.cpp-1.9.6/CMakeLists.txt"), file("out/models/speech.bin"), file("out/models/voice.bin"))
    doLast { check(wanted.all { it.exists() }) { "The speech engine and its models are missing. Run captions/get.py first." } }
}
tasks.named("preBuild") { dependsOn(checkEngine) }

dependencies {
    implementation(project(":addon"))
    testImplementation(libs.junit)
    testImplementation(libs.json) // Android's own exists only on phones
}
