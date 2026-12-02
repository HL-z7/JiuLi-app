plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.hlz7.jiuli"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.hlz7.jiuli"
        minSdk = 26
        targetSdk = 35
        versionCode = 25
        versionName = "0.13.12"
        testInstrumentationRunner = "com.hlz7.jiuli.protocol.MessageHistoryStoreInstrumentation"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    // CI restores the existing certificate outside the checkout. No key or password is committed.
    val signingStore = providers.environmentVariable("ANDROID_SIGNING_STORE_FILE").orNull
    signingConfigs {
        if (signingStore != null) {
            create("distribution") {
                storeFile = file(signingStore)
                storePassword = providers.environmentVariable("ANDROID_SIGNING_STORE_PASSWORD").get()
                keyAlias = providers.environmentVariable("ANDROID_SIGNING_KEY_ALIAS").get()
                keyPassword = providers.environmentVariable("ANDROID_SIGNING_KEY_PASSWORD").get()
            }
        }
    }
    buildTypes {
        release {
            if (signingStore != null) signingConfig = signingConfigs.getByName("distribution")
        }
    }
    packaging {
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += "**/*.so"
        }
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)
    implementation(libs.okhttp)
    implementation(libs.haze)
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation("org.tukaani:xz:1.12")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    debugImplementation(libs.androidx.compose.ui.tooling)
}
