import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.roborazzi)
}

android {
    namespace = "com.nimaa.hidara"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.nimaa.hidara"
        minSdk = 26
        targetSdk = 37
        versionCode = 17
        versionName = "0.13.0"
        // Every build is labelled beta until the first full release
        buildConfigField("boolean", "BETA", "true")
        // The account server; a test build can point at a local one: -PcloudBase=http://10.0.2.2:8787
        val cloudBase = (project.findProperty("cloudBase") as String?) ?: "https://hidara-account.drv0id.workers.dev"
        buildConfigField("String", "CLOUD_BASE", "\"$cloudBase\"")
        // A test copy that installs beside the real app and keeps its own data: -PappIdSuffix=.staging
        val idSuffix = project.findProperty("appIdSuffix") as String?
        // A test copy never updates itself to the real app
        buildConfigField("boolean", "STAGING", (idSuffix != null).toString())
        if (idSuffix != null) {
            applicationIdSuffix = idSuffix
            versionNameSuffix = "-" + idSuffix.trimStart('.')
            manifestPlaceholders["appLabel"] = "hidara " + idSuffix.trimStart('.')
        } else {
            manifestPlaceholders["appLabel"] = "@string/app_name"
        }
        // hidara's own Last.fm API account, when given (-PlastfmKey=… -PlastfmSecret=…); without it
        // Settings asks for the listener's own key, as the desktop app does
        buildConfigField("String", "LASTFM_KEY", "\"${(project.findProperty("lastfmKey") as String?).orEmpty()}\"")
        buildConfigField("String", "LASTFM_SECRET", "\"${(project.findProperty("lastfmSecret") as String?).orEmpty()}\"")
    }

    // The key every published APK is signed with. Android installs an update only when it's
    // signed by the same key as the installed app, so this key must never change or get lost.
    // It lives outside the repo: android/keystore.properties (storeFile, storePassword, keyAlias,
    // keyPassword) or the HIDARA_KEYSTORE* environment variables.
    val keystore = Properties().apply {
        rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
    }
    fun key(name: String, env: String): String? = keystore.getProperty(name) ?: System.getenv(env)
    val releaseKey = key("storeFile", "HIDARA_KEYSTORE")?.let { rootProject.file(it) }?.takeIf { it.exists() }

    signingConfigs {
        if (releaseKey != null) {
            create("release") {
                storeFile = releaseKey
                storePassword = key("storePassword", "HIDARA_KEYSTORE_PASSWORD")
                keyAlias = key("keyAlias", "HIDARA_KEY_ALIAS")
                keyPassword = key("keyPassword", "HIDARA_KEY_PASSWORD") ?: storePassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Without the release key a release build is signed with this PC's debug key, for
            // testing only: android/tools/release.cjs refuses to publish it.
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    // web: the APK from hidara's website, which updates itself.
    // play: for app stores, which deliver updates themselves (stores forbid self-updating apps).
    flavorDimensions += "dist"
    productFlavors {
        create("web") {
            dimension = "dist"
            isDefault = true
            buildConfigField("boolean", "SELF_UPDATE", "true")
        }
        create("play") {
            dimension = "dist"
            buildConfigField("boolean", "SELF_UPDATE", "false")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += setOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/*.kotlin_module")
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

// -Plive runs the tests that talk to the real YouTube Music (LiveEngineTest)
tasks.withType<Test>().configureEach {
    systemProperty("hidara.live", (project.findProperty("live") != null).toString())
    testLogging { showStandardStreams = project.findProperty("live") != null }
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.palette)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.datastore)
    implementation(libs.androidx.work)

    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.media3.exoplayer.hls)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)

    implementation(libs.okhttp)
    implementation(libs.coil.compose)
    implementation(libs.coil.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.guava)
    implementation(libs.newpipe.extractor)
    implementation(libs.reorderable)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.test.junit)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.junit.rule)
}
