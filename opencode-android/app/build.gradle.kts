plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.opencode.android"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.opencode.android"
        minSdk = 26   // Android 8.0 is a support target (validated on SO-02J, see INVESTIGATION.md)
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    packaging {
        // proot must exist as a real file in nativeLibraryDir so the app can exec() it (W^X, TASK §4.7)
        jniLibs { useLegacyPackaging = true }
    }

    // rootfs.tgz is already gzip-compressed; don't let the APK re-deflate it.
    // NB: the asset MUST NOT end in ".gz" — AAPT auto-decompresses ".gz" assets
    // (stores the raw tar and strips the extension), which would break gunzip reads.
    androidResources {
        noCompress += "tgz"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
}

dependencies {
    // 1.8.x — markdown-renderer 0.35.0 needs the newer BasicText overload (TextAutoSize)
    val composeBom = platform("androidx.compose:compose-bom:2025.06.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.core:core-ktx:1.15.0")

    // Compose-native Markdown renderer (Material3) for formatting agent replies
    implementation("com.mikepenz:multiplatform-markdown-renderer-m3:0.35.0")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:okhttp-sse:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // tar extraction for the rootfs asset (gzip via java.util.zip)
    implementation("org.apache.commons:commons-compress:1.27.1")
}
