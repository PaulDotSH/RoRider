import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Release signing lives outside the repository; see README.
val signing = Properties().apply { rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use(::load) }

android {
    namespace = "cmmh.rorider"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        applicationId = "cmmh.rorider"
        minSdk = 26
        targetSdk = 36
        versionCode = 5
        versionName = "0.1.0"
    }
    signingConfigs {
        if (signing.isNotEmpty()) create("release") {
            storeFile = rootProject.file(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Only the Play bundle gets the upload key. APKs handed out directly keep the test key, so they install over each other.
            signingConfig = signingConfigs.findByName("release")?.takeIf { providers.gradleProperty("play").isPresent } ?: signingConfigs.getByName("debug")
        }
    }
    splits { abi { isEnable = !providers.gradleProperty("play").isPresent; reset(); include("arm64-v8a", "armeabi-v7a", "x86_64"); isUniversalApk = false } }
    // The app can be switched to the other language at any time, so both are always installed.
    bundle { language { enableSplit = false } }
    buildFeatures { compose = true; buildConfig = true }
    androidResources { localeFilters += listOf("ro", "en"); generateLocaleConfig = false }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    dependenciesInfo { includeInApk = false; includeInBundle = false }
    lint { warningsAsErrors = false; abortOnError = true }
}

dependencies {
    implementation(project(":engine"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.compose)
    implementation(libs.coroutines.android)
    implementation(libs.mlkit.text)
}

/** The privacy promise, enforced: no build may gain network access, not even through a library. */
abstract class CheckPermissions : DefaultTask() {
    @get:InputFile abstract val manifest: RegularFileProperty
    @TaskAction fun check() {
        val allowed = setOf("android.permission.VIBRATE", "android.permission.QUERY_ADVANCED_PROTECTION_MODE")
        val found = Regex("""<uses-permission[^>]*android:name="([^"]+)"""").findAll(manifest.get().asFile.readText()).map { it.groupValues[1] }
            .filterNot { it.endsWith("DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION") }.toSet()
        check((found - allowed).isEmpty()) { "Unexpected permissions in the merged manifest: ${found - allowed}" }
    }
}
androidComponents.onVariants { v ->
    val name = v.name.replaceFirstChar(Char::uppercase)
    val t = tasks.register<CheckPermissions>("check${name}Permissions") {
        manifest.set(v.artifacts.get(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST))
    }
    tasks.matching { it.name == "assemble$name" || it.name == "bundle$name" }.configureEach { dependsOn(t) }
}
