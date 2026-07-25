plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

/**
 * Нативная часть (llama.cpp) собирается, только если исходники подтянуты
 * скриптом scripts/fetch_llama.sh. Без них APK собирается тоже — приложение
 * тогда работает на экстрактивном пересказе и честно пишет об этом в настройках.
 */
val llamaSources = file("src/main/cpp/third_party/llama.cpp/CMakeLists.txt")
val nativeEnabled = llamaSources.isFile

android {
    namespace = "com.gra.bookdigest"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.gra.bookdigest"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"

        // UI показывает, собран ли JNI-мост, и объясняет запасной режим.
        buildConfigField("boolean", "NATIVE_LLM_ENABLED", nativeEnabled.toString())

        // Huawei Mate X7 — arm64. 32-битный ABI не собираем: модель туда всё равно не влезет.
        ndk {
            abiFilters += "arm64-v8a"
        }

        if (nativeEnabled) {
            externalNativeBuild {
                cmake {
                    arguments += listOf(
                        "-DANDROID_STL=c++_shared",
                        "-DCMAKE_BUILD_TYPE=Release",
                        "-DGGML_OPENMP=OFF",
                        "-DGGML_LLAMAFILE=OFF",
                    )
                    cppFlags += "-O3"
                }
            }
        }
    }

    if (nativeEnabled) {
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
                version = "3.22.1"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
            applicationIdSuffix = ".debug"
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
        compose = true
        buildConfig = true
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}")
        jniLibs.useLegacyPackaging = false
    }
}

dependencies {
    implementation(project(":core"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.datastore.preferences)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    debugImplementation(libs.compose.ui.tooling)
}
