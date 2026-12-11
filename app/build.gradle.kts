import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "app.postfocus"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.postfocus"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"

        // Le Xiaomi 14T est en arm64. Pour un émulateur x86_64 :
        //   ./gradlew assembleDebug -PpostfocusAbis=arm64-v8a,x86_64
        // (OpenCV et ONNX Runtime embarquent des bibliothèques natives par architecture.)
        val abis = providers.gradleProperty("postfocusAbis").orNull ?: "arm64-v8a"
        ndk { abiFilters += abis.split(",").map { it.trim() } }
    }

    buildTypes {
        release {
            // Pas de minification : OpenCV/ONNX Runtime utilisent JNI et la réflexion.
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true }

    // Le modèle ONNX ne doit pas être compressé dans l'APK (lecture directe, copie rapide).
    androidResources { noCompress += "onnx" }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        freeCompilerArgs.add("-opt-in=kotlin.RequiresOptIn")
    }
}

dependencies {
    implementation(project(":core"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)

    implementation(libs.onnxruntime.android)
    implementation(libs.opencv)
}
