plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "app.snailpace"
    compileSdk = 35
    defaultConfig {
        applicationId = "app.snailpace"
        minSdk = 28
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }
    // Personal sideload key, kept in the repo so new builds install over old ones. Use a private key for a store release.
    signingConfigs.create("sideload") {
        storeFile = file("sideload.keystore"); storePassword = "android"; keyAlias = "snailpace"; keyPassword = "android"
    }
    buildTypes {
        debug { signingConfig = signingConfigs["sideload"] }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs["sideload"]
        }
    }
    testOptions.unitTests.isIncludeAndroidResources = true
    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
