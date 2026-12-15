import java.util.Properties

plugins {
    id("com.android.application")
}

// 本地签名配置（keystore/ 已在 .gitignore 中；CI 通过 GitHub Secrets 注入同名环境变量）
val localSigning = Properties().apply {
    val f = rootProject.file("keystore/release.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val releaseStore = System.getenv("KEYSTORE_FILE")?.let { rootProject.file(it) }
    ?: rootProject.file("keystore/release.keystore")
val releaseStorePassword = System.getenv("KEYSTORE_PASSWORD")
    ?: localSigning.getProperty("storePassword")
val releaseKeyAlias = System.getenv("KEY_ALIAS")
    ?: localSigning.getProperty("keyAlias", "bangprint")
val releaseKeyPassword = System.getenv("KEY_PASSWORD")
    ?: localSigning.getProperty("keyPassword")

android {
    namespace = "com.bangprint.t02"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.bangprint.t02"
        minSdk = 26
        targetSdk = 34
        versionCode = 10
        versionName = "1.9.0"
    }

    signingConfigs {
        // 固定调试签名，保证命令行构建出的 APK 可直接安装/覆盖升级
        getByName("debug") {
            val ks = rootProject.file("keystore/debug.keystore")
            if (ks.exists()) {
                storeFile = ks
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
        create("release") {
            if (releaseStore.exists() && !releaseStorePassword.isNullOrEmpty()) {
                storeFile = releaseStore
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("debug")
        }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = if (releaseStore.exists() && !releaseStorePassword.isNullOrEmpty()) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
