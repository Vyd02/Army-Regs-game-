plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.quiet.launcher"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.quiet.launcher"
        minSdk = 34 // the Pixel 9 Pro shipped with Android 14
        targetSdk = 36
        versionCode = 3
        versionName = "2.0"
    }

    // The signing key never goes in the repository. See README.
    val key = System.getenv("QUIET_KEYSTORE")
    if (key != null) signingConfigs.create("own") {
        storeFile = file(key)
        storePassword = System.getenv("QUIET_KEYSTORE_PASSWORD")
        keyAlias = "quiet"
        keyPassword = System.getenv("QUIET_KEYSTORE_PASSWORD")
    }
    buildTypes {
        release {
            signingConfig = if (key != null) signingConfigs.getByName("own") else signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // Leaves out the encrypted dependency list Google Play would otherwise get.
    dependenciesInfo { includeInApk = false; includeInBundle = false }
    testOptions.unitTests.isIncludeAndroidResources = true
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    // The app itself uses no libraries. These are for tests only.
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16")
    testImplementation("org.mockito:mockito-core:5.14.2")
}
