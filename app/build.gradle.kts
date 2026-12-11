plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// CI 会注入固定签名（仓库 secrets），本地没这个环境变量时退回默认 debug 签名
val ksPath: String? = System.getenv("NBB_KS_FILE")

android {
    namespace = "com.ljf.nowbarbridge"
    compileSdk = 36
    compileSdkMinor = 1

    defaultConfig {
        applicationId = "com.ljf.nowbarbridge"
        minSdk = 26
        targetSdk = 36
        versionCode = 7
        versionName = "0.5.2"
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

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
}
