plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// CI 会注入固定签名（仓库 secrets），本地没这个环境变量时退回默认 debug 签名
val ksPath: String? = System.getenv("NBB_KS_FILE")

android {
    namespace = "com.ljf.nowbarbridge"
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        applicationId = "com.ljf.nowbarbridge"
        minSdk = 26
        targetSdk = 36
        versionCode = 8
        versionName = "0.6.0"
    }

    buildFeatures {
        compose = true
    }

    signingConfigs {
        if (ksPath != null) {
            create("fixed") {
                storeFile = file(ksPath)
                storeType = "PKCS12"
                storePassword = System.getenv("NBB_KS_PASSWORD")
                keyAlias = System.getenv("NBB_KS_ALIAS")
                keyPassword = System.getenv("NBB_KS_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
        debug {
            if (ksPath != null) {
                signingConfig = signingConfigs.getByName("fixed")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
}
