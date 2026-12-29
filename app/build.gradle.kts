import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val defaultAmapKey = Properties().apply {
    val local = rootProject.file("local.properties")
    if (local.isFile) local.inputStream().use { load(it) }
}.getProperty("amap.web.key")?.trim()?.takeIf { it.isNotEmpty() }
    ?: System.getenv("AMAP_WEB_KEY").orEmpty().trim()
require(defaultAmapKey.matches(Regex("[a-zA-Z0-9_-]{0,128}"))) { "Invalid Amap Web key format" }

val releaseSigningFile = (findProperty("signingPropertiesFile") as String?)?.let { file(it) }
    ?: file("${System.getProperty("user.home")}/.config/android-signing/harlan-signing.properties")
val releaseSigningProps = Properties().apply {
    if (releaseSigningFile.isFile) {
        releaseSigningFile.inputStream().use { load(it) }
    }
}

android {
    namespace = "com.icar03.localvoice"
    compileSdk = 35
    ndkVersion = "26.3.11579264"

    defaultConfig {
        applicationId = "com.icar03.localvoice"
        minSdk = 26
        targetSdk = 28
        versionCode = 22
        versionName = "2.0.2"
        buildConfigField("String", "DEFAULT_AMAP_WEB_KEY", "\"$defaultAmapKey\"")
        ndk {
            abiFilters += "arm64-v8a"
        }
        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DANDROID_STL=c++_static",
                    "-DBUILD_SHARED_LIBS=OFF",
                )
                cppFlags += listOf("-O3", "-DNDEBUG")
                cFlags += listOf("-O3", "-DNDEBUG")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    signingConfigs {
        val envStore = System.getenv("KEYSTORE_PATH")
        if (releaseSigningProps.containsKey("storeFile")) {
            create("release") {
                storeFile = file(releaseSigningProps.getProperty("storeFile"))
                storePassword = releaseSigningProps.getProperty("storePassword")
                keyAlias = releaseSigningProps.getProperty("keyAlias")
                keyPassword = releaseSigningProps.getProperty("keyPassword")
                enableV1Signing = true
                enableV2Signing = true
            }
        } else if (!envStore.isNullOrBlank()) {
            create("release") {
                storeFile = file(envStore)
                storePassword = System.getenv("KEYSTORE_PASSWORD") ?: ""
                keyAlias = System.getenv("KEY_ALIAS") ?: ""
                keyPassword = System.getenv("KEY_PASSWORD") ?: ""
                enableV1Signing = true
                enableV2Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isDebuggable = false
            signingConfig = signingConfigs.findByName("release")
        }
    }

    buildFeatures {
        buildConfig = true
        aidl = true
    }

    packaging {
        jniLibs {
            pickFirsts += listOf("**/libc++_shared.so")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    lint {
        // Head-unit sideload app intentionally targets Android 9 (API 28), not Google Play.
        disable += "ExpiredTargetSdkVersion"
    }
}

dependencies {
    implementation("org.osmdroid:osmdroid-android:6.1.20")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.zxing:core:3.5.3")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
