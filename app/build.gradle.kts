plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.ltm.dynamichyper"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.ltm.dynamichyper"
        minSdk = 33
        targetSdk = 37
        versionCode = 117
        versionName = "2.9.2-beta"

        val billingBaseUrl = (project.findProperty("BILLING_BASE_URL") as? String)
            ?: "https://dynamichyper-api.tranlocbtr99.workers.dev"
        buildConfigField("String", "BILLING_BASE_URL", "\"$billingBaseUrl\"")

        // Payload mode mặc định: rootTruePicInfo (ép root.isShowNotification=true + picInfo cho Đảo Chờ).
        // Build thử nghiệm khác: -PpayloadMode=legacy|rootTrue
        val payloadMode = (project.findProperty("payloadMode") as? String) ?: "rootTruePicInfo"
        require(payloadMode in setOf("legacy", "rootTrue", "rootTruePicInfo")) {
            "payloadMode không hợp lệ: $payloadMode"
        }
        buildConfigField("String", "PAYLOAD_MODE", "\"$payloadMode\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isMinifyEnabled = true
            isShrinkResources = true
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
        aidl = true
        buildConfig = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.datastore.preferences)

    // Liquid Glass UI Effects
    implementation(libs.haze)
    implementation(libs.haze.materials)
    implementation(libs.androidx.palette.ktx)

    // Xiaomi Focus Notification Kit & Protocol
    implementation(libs.hyperisland.kit)
    implementation(libs.gson)

    // Shizuku Integration
    implementation(libs.api)
    implementation(libs.provider)

    // Room Database
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

