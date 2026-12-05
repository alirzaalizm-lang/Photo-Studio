import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Release signing comes from the environment (CI secrets) or keystore.properties; nothing secret
// is committed. Without a configured key, CI signs the release with a throwaway key it generates
// (see .github/workflows/android.yml) and says so in the build summary.
val signingProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun signingValue(key: String, env: String): String? = System.getenv(env)?.takeIf { it.isNotBlank() } ?: signingProps.getProperty(key)

android {
    namespace = "com.graphix.studio"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.alireza.photostudio"
        // API 24 (Android 7.0): see docs/android/FEASIBILITY.md § Minimum SDK.
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0-alpha"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // One APK per CPU type (the engine library is ~60 MB per ABI) plus a universal APK.
    // The ABIs are those the engine was built for (scripts/build-rust-android.sh); armeabi-v7a is
    // added by CI only when its experimental build succeeds.
    splits {
        abi {
            isEnable = true
            reset()
            include(*(System.getenv("GRAPHIX_ABIS") ?: "arm64-v8a,x86_64").split(',').map { it.trim() }.filter { it.isNotEmpty() }.toTypedArray())
            isUniversalApk = true
        }
    }

    signingConfigs {
        create("release") {
            val store = signingValue("storeFile", "GRAPHIX_KEYSTORE")
            if (store != null) {
                storeFile = file(store)
                storePassword = signingValue("storePassword", "GRAPHIX_KEYSTORE_PASSWORD")
                keyAlias = signingValue("keyAlias", "GRAPHIX_KEY_ALIAS")
                keyPassword = signingValue("keyPassword", "GRAPHIX_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            val rel = signingConfigs.getByName("release")
            if (rel.storeFile != null) signingConfig = rel
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }

    // Lint still runs (`./gradlew lint`), but it must not block producing the APKs.
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    packaging {
        // The engine library is compressed in the APK (about half the download) and extracted
        // at install time; this also sidesteps 16 KB zip alignment of uncompressed libraries.
        jniLibs { useLegacyPackaging = true }
        resources { excludes += setOf("/META-INF/{AL2.0,LGPL2.1}") }
    }
    androidResources { generateLocaleConfig = true }
    testOptions { animationsDisabled = true }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
