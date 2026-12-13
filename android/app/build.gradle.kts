plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val roomlyVersionCode = providers.environmentVariable("ROOMLY_VERSION_CODE")
    .orNull
    ?.toIntOrNull()
    ?: 1

android {
    namespace = "com.roomly.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.roomly.app"
        minSdk = 26
        targetSdk = 35
        versionCode = roomlyVersionCode
        versionName = "0.1.$roomlyVersionCode"
        buildConfigField("String", "API_BASE_URL", "\"https://film.tendercheck.pro:8086\"")
        buildConfigField("String", "TURNSTILE_SITE_KEY", "\"0x4AAAAAAGs-4YdvnWboVNWd\"")
    }

    signingConfigs {
        create("release") {
            storeFile = file(
                providers.environmentVariable("ROOMLY_KEYSTORE_PATH")
                    .orElse("roomly-release.jks")
                    .get()
            )
            storePassword = providers.environmentVariable("ROOMLY_KEYSTORE_PASSWORD").orNull ?: ""
            keyAlias = providers.environmentVariable("ROOMLY_KEY_ALIAS").orNull ?: ""
            keyPassword = providers.environmentVariable("ROOMLY_KEY_PASSWORD").orNull ?: ""
        }
    }

    buildTypes {
        getByName("release") {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = false
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
