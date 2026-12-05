import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.serialization)
    id("echo.android.compose")
    id("echo.android.screenshots")
}

// Release version: -Pecho.versionName=1.2.3 (the android-release workflow passes it from the tag android-v1.2.3).
val echoVersionName: String = providers.gradleProperty("echo.versionName").getOrElse("0.1.0")
// Where the in-app update check reads releases. Only for testing against a local copy of GitHub's API (a debug
// build may then reach http://10.0.2.2, see src/debug/res/xml/debug_network.xml); releases keep the defaults.
val echoUpdatesApi: String = providers.gradleProperty("echo.updatesApi").getOrElse("https://api.github.com")
val echoUpdatesRepo: String = providers.gradleProperty("echo.updatesRepo").getOrElse("PrathameshBelvalkar/web-asmrone")
val echoVersionCode: Int = run {
    val parts = echoVersionName.substringBefore('-').split('.').map { it.toIntOrNull() }
    require(parts.size == 3 && parts.all { it != null && it in 0..99 }) {
        "echo.versionName must be MAJOR.MINOR.PATCH with each part 0..99, got '$echoVersionName'"
    }
    val (major, minor, patch) = parts.map { it!! }
    // Always increases with the version, so Android installs each release over the previous one.
    major * 10_000 + minor * 100 + patch
}

// Release signing: from the environment (CI) or local.properties (your machine), never committed.
// Without a keystore, release builds are signed with the debug key so they still build and install.
val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.isFile) file.inputStream().use { load(it) }
}
fun signingValue(env: String, local: String): String? =
    providers.environmentVariable(env).orNull?.takeIf { it.isNotBlank() }
        ?: localProperties.getProperty(local)?.takeIf { it.isNotBlank() }
val releaseKeystore = signingValue("ECHO_KEYSTORE_PATH", "echo.keystore.path")
val releaseKeystorePassword = signingValue("ECHO_KEYSTORE_PASSWORD", "echo.keystore.password")
val releaseKeyAlias = signingValue("ECHO_KEY_ALIAS", "echo.key.alias")
val releaseKeyPassword = signingValue("ECHO_KEY_PASSWORD", "echo.key.password")
val hasReleaseKey = listOf(releaseKeystore, releaseKeystorePassword, releaseKeyAlias, releaseKeyPassword)
    .all { it != null }

android {
    namespace = "app.echo.android"
    compileSdk = libs.versions.compileSdk.get().toInt()
    compileSdkMinor = libs.versions.compileSdkMinor.get().toInt()

    defaultConfig {
        applicationId = "app.echo.android" // placeholder
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = echoVersionCode
        versionName = echoVersionName
        // Pins the fake catalogue for device tests (src/androidTest/.../EchoTestRunner.kt).
        testInstrumentationRunner = "app.echo.android.EchoTestRunner"
        buildConfigField("String", "UPDATES_API", "\"$echoUpdatesApi\"")
        buildConfigField("String", "UPDATES_REPO", "\"$echoUpdatesRepo\"")
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = file(releaseKeystore!!)
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        // Robolectric and screenshot tests never reach the network: the container serves FakeCatalog.
        unitTests.all { it.systemProperty("echo.catalog", "fake") }
        // §12.3 device tests: no window animations, so waits are about the app, not the transitions.
        animationsDisabled = true
    }

    lint {
        warningsAsErrors = false
        abortOnError = true
    }
}

// Every screen @Preview under feature/ is a Roborazzi screenshot test (design.md §12.2).
roborazzi {
    generateComposePreviewRobolectricTests {
        enable = true
        packages = listOf("app.echo.android.feature")
        includePrivatePreviews = true
    }
}

kotlin {
    jvmToolchain(libs.versions.jvmTarget.get().toInt())
}

dependencies {
    implementation(project(":designsystem"))
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    // 3.7 / H.11 Theater: video playback (HLS and progressive) and its Compose surface.
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.ui.compose)
    // ASMR audio: the background player and its lock-screen controls (player/PlaybackService).
    implementation(libs.media3.session)
    implementation(project(":data"))
    implementation(project(":services"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.reorderable)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.timber)
    // Compose, Material 3 and tooling come from echo.android.compose; Roborazzi from echo.android.screenshots.

    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.media3.test.utils)
    testImplementation(libs.media3.test.utils.robolectric)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.espresso.core)
    androidTestImplementation(libs.compose.ui.test.junit4)
    // ComponentActivity for tests that host a screen on its own (BackNavigationTest).
    debugImplementation(libs.compose.ui.test.manifest)
}
