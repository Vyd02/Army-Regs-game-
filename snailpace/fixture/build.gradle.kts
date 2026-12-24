// Test stand-in for a reels app: `--es mode reels` opens a full-screen pager, `--es mode feed` an ordinary list.
plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "app.snailpace.fixture"
    compileSdk = 35
    defaultConfig { applicationId = "app.snailpace.fixture"; minSdk = 28; targetSdk = 35; versionCode = 1; versionName = "1" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies { implementation("androidx.viewpager2:viewpager2:1.1.0") }
