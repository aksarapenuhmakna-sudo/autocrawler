import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("kotlin-kapt")
}

android {
    namespace = "com.data.autocrawler"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.data.autocrawler"
        // POI 5.x memakai MethodHandle.invoke → minimal API 26 (Android 8).
        minSdk = 26
        targetSdk = 35
        // Versi dibaca dari app/version.properties agar bisa di-bump otomatis
        // oleh publish.ps1 sebelum push ke GitHub.
        val versionProps = Properties().apply {
            file("version.properties").inputStream().use { load(it) }
        }
        versionCode = versionProps.getProperty("VERSION_CODE").toInt()
        versionName = versionProps.getProperty("VERSION_NAME")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Kredensial dibaca dari local.properties (gitignored) agar tidak bocor ke GitHub.
        // Selama masih "ISI_...", ApiClient otomatis memakai fallback DuckDuckGo.
        val searchProps = Properties().apply {
            val f = rootProject.file("local.properties")
            if (f.exists()) f.inputStream().use { load(it) }
        }
        buildConfigField(
            "String", "SEARCH_API_KEY",
            "\"${searchProps.getProperty("SEARCH_API_KEY", "ISI_API_KEY_ANDA")}\""
        )
        buildConfigField(
            "String", "SEARCH_ENGINE_ID",
            "\"${searchProps.getProperty("SEARCH_ENGINE_ID", "ISI_CX_ANDA")}\""
        )

        // Repo GitHub tempat APK release di-publish. Sesuaikan kalau nama repo berbeda.
        buildConfigField("String", "UPDATE_REPO", "\"aksarapenuhmakna-sudo/autocrawler\"")
    }

    // Kunci debug yang sama dipakai lokal (Android Studio) dan GitHub Actions,
    // supaya APK baru bisa menimpa APK lama tanpa uninstall.
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storeType = "JKS"
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    packagingOptions {
        resources.excludes += setOf(
            "META-INF/DEPENDENCIES",
            "META-INF/LICENSE",
            "META-INF/LICENSE.txt",
            "META-INF/NOTICE",
            "META-INF/NOTICE.txt"
        )
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.multidex:multidex:2.0.1")

    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.2")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jsoup:jsoup:1.17.2")
    implementation("org.apache.poi:poi-ooxml:5.2.5") {
        exclude(group = "commons-logging", module = "commons-logging")
    }

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    kapt("androidx.room:room-compiler:2.6.1")
}
