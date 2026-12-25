plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "app.lingo.speak"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "app.lingo.speak"
        minSdk = 28
        targetSdk = 37
        versionCode = 7
        versionName = "0.5.0-beta"
    }

    // One file for phones and one for the emulator, instead of a double-sized file for both.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "x86_64")
            isUniversalApk = false
        }
    }

    buildTypes {
        release {
            // Installed by hand on two phones: the key of this computer is enough, and an update
            // built here keeps the data. A store would need its own key.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        jniLibs.excludes += listOf("lib/x86/**", "lib/armeabi-v7a/**")
    }
}

// Screens and database run on this computer, without an emulator: see src/test.
android.testOptions.unitTests {
    isIncludeAndroidResources = true
    all {
        it.maxHeapSize = "3g"
        // Pictures of the screens, to be looked at by people.
        it.systemProperty("lingo.shots", layout.buildDirectory.dir("reports/screens").get().asFile.path)
        // How often CyclesTest goes each way: -Plingo.cycles=100 in the lab of the cycles.
        providers.gradleProperty("lingo.cycles").orNull?.let { n -> it.systemProperty("lingo.cycles", n) }
    }
}

// Kept in Git so that a future version can move people's data instead of losing it.
ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    implementation(project(":core"))
    implementation(platform(libs.compose.bom))
    implementation(libs.androidx.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.androidx.navigation)
    implementation(libs.androidx.datastore)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.animation)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.onnxruntime.android)
    implementation(libs.litertlm.android)
    implementation(variantOf(libs.sherpa.onnx) { artifactType("aar") })

    debugImplementation(libs.compose.ui.test.manifest)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.room.testing)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
}
