plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "io.stateoftheart.btaim"
    // Current Compose libraries need the 37.2 platform to compile; targetSdk stays at 36.
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "io.stateoftheart.btaim"
        minSdk = 28 // BluetoothHidDevice appeared in API 28
        targetSdk = 36
        versionCode = 10
        versionName = "0.5.1"
        // -Pbtaim.idSuffix=.test builds a copy that installs next to the regular app, for trying things out.
        providers.gradleProperty("btaim.idSuffix").orNull?.let { applicationIdSuffix = it }
    }
    buildTypes {
        release {
            // R8 takes the APK from ~34 MB to a few MB and makes Compose noticeably smoother.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // A plain Gradle build is signed with the debug key so that it installs right away.
            // build.sh asks for an unsigned APK instead and signs it with the release keystore.
            signingConfig = if (providers.gradleProperty("btaim.unsigned").isPresent) null else signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        aidl = true // the interface of the root helper, see root/RootService.kt
    }
}

kotlin {
    compilerOptions {
        optIn.add("androidx.compose.material3.ExperimentalMaterial3Api")
        optIn.add("androidx.compose.foundation.layout.ExperimentalLayoutApi")
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    // Root access through Sui or Shizuku, for pairing with hosts that want the keyboard alone.
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}
