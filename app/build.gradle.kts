plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.bcova.namplayer"
    compileSdk = 35
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "com.bcova.namplayer"
        minSdk = 26 // Android 8.0: AAudio low-latency audio
        targetSdk = 35
        // Raise versionCode by 1 for every build you share, or phones won't install it as an update.
        versionCode = 6
        versionName = "1.4.0"

        // TONE3000 publishable key (client_id). Safe to ship in the app, per TONE3000's docs.
        // Set in gradle.properties as t3kClientId. NEVER put the secret key (t3k_cs_…) here.
        val t3kClientId = (project.findProperty("t3kClientId") as String?).orEmpty()
        buildConfigField("String", "T3K_CLIENT_ID", "\"$t3kClientId\"")
        // In-app full catalog search: see gradle.properties before sharing the app.
        val fullSearch = (project.findProperty("t3kFullCatalogSearch") as String?).toBoolean()
        buildConfigField("boolean", "T3K_FULL_CATALOG_SEARCH", fullSearch.toString())
        // In-app favorite/unfavorite: see gradle.properties before sharing the app.
        val inAppFavorites = (project.findProperty("t3kInAppFavorites") as String?).toBoolean()
        buildConfigField("boolean", "T3K_IN_APP_FAVORITES", inAppFavorites.toString())

        ndk {
            // arm64 = real phones; x86_64 = the Android Studio emulator.
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=c++_shared")
            }
        }
    }

    signingConfigs {
        // A shared TEST key kept in the repo, so debug APKs built anywhere (Android Studio, the
        // cloud, CI) install over each other as updates. Not for release: use your own private key.
        getByName("debug") {
            storeFile = file("ampfield-debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
        prefab = true // lets CMake find Oboe from the Gradle dependency
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(libs.oboe)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.browser)
    implementation(libs.coil.compose)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    debugImplementation(libs.androidx.compose.ui.tooling)
    testImplementation(libs.junit)
}
