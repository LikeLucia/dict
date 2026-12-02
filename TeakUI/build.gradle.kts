plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.aritxonly.teak.common"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        minSdk = 33
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
    }
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    // Public API exposes Compose / Miuix types (Backdrop, Shape, MiuixTheme colors).
    api("org.jetbrains.compose.runtime:runtime:1.13.0-rc01")
    api("org.jetbrains.compose.foundation:foundation:1.13.0-rc01")
    api("org.jetbrains.compose.ui:ui:1.13.0-rc01")
    api("org.jetbrains.compose.animation:animation:1.13.0-rc01")
    api("androidx.compose.material3:material3:1.5.0-alpha22")
    api("top.yukonga.miuix.kmp:miuix-ui:0.9.5-rc03")
    api("top.yukonga.miuix.kmp:miuix-preference:0.9.5-rc03")
    api("top.yukonga.miuix.kmp:miuix-glass:0.9.5-rc03")
    api("top.yukonga.miuix.kmp:miuix-nav:0.9.5-rc03")
    api("top.yukonga.miuix.kmp:miuix-blur:0.9.5-rc03")
    api("top.yukonga.miuix.kmp:miuix-icons-symbol:0.9.5-rc03")
    api("io.github.kyant0:shapes:1.2.0")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core-ktx:1.17.0")
}
