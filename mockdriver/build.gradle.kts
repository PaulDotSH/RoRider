plugins { alias(libs.plugins.android.application) }

// Test tool, never shipped: poses as the driver apps so the whole chain can be tried without them.
android {
    namespace = "cmmh.mockdriver"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig { minSdk = 26; targetSdk = 36; versionCode = 1; versionName = "1" }
    flavorDimensions += "app"
    productFlavors {
        create("bolt") { dimension = "app"; applicationId = "ee.mtakso.driver"; manifestPlaceholders["label"] = "MOCK Bolt" }
        create("uber") { dimension = "app"; applicationId = "com.ubercab.driver"; manifestPlaceholders["label"] = "MOCK Uber" }
    }
    sourceSets["main"].assets.directories.add("../testdata/screenshots")
    sourceSets["main"].assets.directories.add("../store/graphics")
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
