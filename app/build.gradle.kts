plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.modstudio.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.modstudio.app"
        minSdk = 29          // MediaStore.Downloads (không cần quyền lưu trữ) + exec từ nativeLibraryDir
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false   // bật R8 sau khi test kỹ (apksig/BouncyCastle cần keep rule)
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }

    packaging {
        resources.excludes += setOf(
            "/META-INF/{AL2.0,LGPL2.1}",
            "META-INF/versions/**",
            "META-INF/DEPENDENCIES",
            "META-INF/INDEX.LIST",
        )
        // Cần nếu sau này nhúng binary aapt2 dưới dạng libaapt2.so (xem docs/)
        jniLibs.useLegacyPackaging = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.navigation.compose)

    implementation(libs.okhttp)                         // gọi REST Gemini
    implementation(libs.kotlinx.serialization.json)     // dựng/parse JSON
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.security.crypto)       // EncryptedSharedPreferences
    implementation(libs.coil.compose)                   // xem trước ảnh
    implementation(libs.apksig)                         // ký APK v1/v2/v3
    implementation(libs.bouncycastle.prov)              // tạo keystore debug (cert tự ký)
    implementation(libs.bouncycastle.pkix)

    debugImplementation(libs.androidx.compose.ui.tooling)
}
