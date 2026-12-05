import java.io.StringReader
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
        // POI 5.x memakai MethodHandle.invoke â†’ minimal API 26 (Android 8).
        minSdk = 26
        targetSdk = 35
        // Versi dibaca dari app/version.properties agar bisa di-bump otomatis
        // oleh publish.ps1 sebelum push ke GitHub.
        // removePrefix("\uFEFF") supaya file yang tersimpan dengan BOM (mis. dari
        // Set-Content PowerShell lama) tetap terbaca dan VERSION_CODE tidak null.
        val versionProps = Properties().apply {
            val raw = file("version.properties").readText().removePrefix("\uFEFF")
            StringReader(raw).use { load(it) }
        }
        versionCode = versionProps.getProperty("VERSION_CODE").toInt()
        versionName = versionProps.getProperty("VERSION_NAME")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Kredensial dibaca dari local.properties (gitignored) agar tidak bocor ke GitHub.
        // Selama masih "ISI_...", ApiClient otomatis memakai fallback DuckDuckGo.
        val searchProps = Properties().apply {
            val f = rootProject.file("local.properties")
            if (f.exists()) {
                StringReader(f.readText().removePrefix("\uFEFF")).use { load(it) }
            }
        }
        buildConfigField(
            "String", "SEARCH_API_KEY",
            "\"${searchProps.getProperty("SEARCH_API_KEY", "ISI_API_KEY_ANDA")}\""
        )
        buildConfigField(
            "String", "SEARCH_ENGINE_ID",
            "\"${searchProps.getProperty("SEARCH_ENGINE_ID", "ISI_CX_ANDA")}\""
        )
        // Tavily (https://tavily.com) — opsional, free tier 1.000 kredit/bulan.
        // Kalau kosong, aplikasi memakai DuckDuckGo/Bing seperti biasa.
        buildConfigField(
            "String", "TAVILY_API_KEY",
            "\"${searchProps.getProperty("TAVILY_API_KEY", "ISI_TAVILY_KEY")}\""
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
