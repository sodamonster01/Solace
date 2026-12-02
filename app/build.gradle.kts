plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.vaehl.solace"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.vaehl.solace"
        minSdk = 30
        targetSdk = 37
        versionCode = 8
        versionName = "0.8.0"
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
    packaging {
        jniLibs {
            useLegacyPackaging = true
            pickFirsts += listOf("**/libc++_shared.so")
        }
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.litertlm.android)
    implementation(files("libs/sherpa-onnx-1.13.8.aar"))
    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation("com.caverock:androidsvg-aar:1.4")
    implementation("io.github.aatricks:llmedge:0.4.7.2") {
        exclude(group = "com.microsoft.onnxruntime")
        exclude(group = "com.google.mlkit")
        exclude(group = "com.google.android.gms")
    }
}
