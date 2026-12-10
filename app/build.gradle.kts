import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

fun resolveDriveConfig(propKey: String, envKey: String): String {
    val fromGradleProp = (project.findProperty(propKey) as? String)?.trim().orEmpty()
    val fromLocalProps = run {
        val f = rootProject.file("local.properties")
        if (f.isFile) {
            val props = Properties()
            f.inputStream().use { props.load(it) }
            props.getProperty(propKey, "").trim()
        } else {
            ""
        }
    }
    val fromEnv = System.getenv(envKey)?.trim().orEmpty()
    val raw = fromGradleProp.ifBlank { fromLocalProps }.ifBlank { fromEnv }
    return raw.replace("\\", "\\\\").replace("\"", "\\\"")
}

val driveTvClientId = resolveDriveConfig("wavetvDriveTvClientId", "WAVETV_DRIVE_TV_CLIENT_ID")
val driveTvClientSecret = resolveDriveConfig("wavetvDriveTvClientSecret", "WAVETV_DRIVE_TV_CLIENT_SECRET")
val defaultStreamHost = resolveDriveConfig("wavetvStreamHost", "WAVETV_STREAM_HOST")
val defaultStreamUsername = resolveDriveConfig("wavetvStreamUsername", "WAVETV_STREAM_USERNAME")
val defaultStreamPassword = resolveDriveConfig("wavetvStreamPassword", "WAVETV_STREAM_PASSWORD")
val defaultLocalMarket = resolveDriveConfig("wavetvLocalMarket", "WAVETV_LOCAL_MARKET").ifBlank { "ALL" }
val defaultLocalDvrUrl = resolveDriveConfig("wavetvLocalDvrUrl", "WAVETV_LOCAL_DVR_URL")
val defaultLocalDvrToken = resolveDriveConfig("wavetvLocalDvrToken", "WAVETV_LOCAL_DVR_TOKEN")
val otaTrack = resolveDriveConfig("wavetvOtaTrack", "WAVETV_OTA_TRACK").ifBlank {
    when {
        defaultLocalMarket.equals("BAY_AREA", ignoreCase = true) -> "bayarea"
        defaultLocalMarket.equals("SAN_DIEGO", ignoreCase = true) -> "sandiego"
        else -> "public"
    }
}
val otaManifestUrl = resolveDriveConfig("wavetvOtaManifestUrl", "WAVETV_OTA_MANIFEST_URL")
    .ifBlank { "https://raw.githubusercontent.com/Mrnapoleon/wavetv/main/ota/latest.json" }
val releaseKeystorePath = resolveDriveConfig("wavetvKeystorePath", "WAVETV_KEYSTORE_PATH")
    .ifBlank { "../wavetv-release.jks" }
val releaseStorePassword = resolveDriveConfig("wavetvKeystorePassword", "WAVETV_KEYSTORE_PASSWORD")
val releaseKeyPassword = resolveDriveConfig("wavetvKeyPassword", "WAVETV_KEY_PASSWORD").ifBlank { releaseStorePassword }

android {
    namespace = "com.wavetv.iptv"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.wavetv.iptv"
        minSdk = 25
        targetSdk = 35
        versionCode = 44
        versionName = "1.20.13"

        buildConfigField("String", "DRIVE_TV_CLIENT_ID", "\"$driveTvClientId\"")
        buildConfigField("String", "DRIVE_TV_CLIENT_SECRET", "\"$driveTvClientSecret\"")
        buildConfigField("String", "DEFAULT_STREAM_HOST", "\"$defaultStreamHost\"")
        buildConfigField("String", "DEFAULT_STREAM_USERNAME", "\"$defaultStreamUsername\"")
        buildConfigField("String", "DEFAULT_STREAM_PASSWORD", "\"$defaultStreamPassword\"")
        buildConfigField("String", "DEFAULT_LOCAL_MARKET", "\"$defaultLocalMarket\"")
        buildConfigField("String", "DEFAULT_LOCAL_DVR_URL", "\"$defaultLocalDvrUrl\"")
        buildConfigField("String", "DEFAULT_LOCAL_DVR_TOKEN", "\"$defaultLocalDvrToken\"")
        buildConfigField("String", "OTA_TRACK", "\"$otaTrack\"")
        buildConfigField("String", "OTA_MANIFEST_URL", "\"$otaManifestUrl\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    val hasReleaseSigning = file(releaseKeystorePath).isFile && releaseStorePassword.isNotBlank()
    if (hasReleaseSigning) {
        signingConfigs {
            create("release") {
                storeFile = file(releaseKeystorePath)
                storePassword = releaseStorePassword
                keyAlias = "wavetv"
                keyPassword = releaseKeyPassword
                enableV1Signing = true
                enableV2Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            applicationIdSuffix = ".debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.4")

    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Media3 ExoPlayer + Jellyfin FFmpeg decoder (AC3 / EAC3 / DTS / MP2 software fallback)
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.5.1")
    implementation("androidx.media3:media3-exoplayer-rtsp:1.5.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.5.0+1")

    // Room SQLite (KSP)
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // Networking, Images, QR Code, Embedded LAN Web Server
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("com.google.zxing:core:3.5.4")
    implementation("org.nanohttpd:nanohttpd:2.3.1")

    // Unit tests
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("org.json:json:20240303")
    testImplementation("xmlpull:xmlpull:1.1.3.1")
    testImplementation("net.sf.kxml:kxml2:2.3.0")
}
