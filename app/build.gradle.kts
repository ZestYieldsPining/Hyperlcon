plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.hypericon.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.hypericon.app"
        minSdk = 34
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0-alpha0"
    }

    signingConfigs {
        getByName("debug") {
            storeFile = file("signing/hypericon-debug.jks")
            storePassword = "hypericon"
            keyAlias = "hypericon-debug"
            keyPassword = "hypericon"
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

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.yukihook.api)
    ksp(libs.yukihook.ksp)
    compileOnly(libs.xposed.api)
    implementation(libs.dexkit)
    implementation(libs.libsu.core)

    testImplementation(libs.junit)
}
