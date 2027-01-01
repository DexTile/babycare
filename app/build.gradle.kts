import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val ghRunNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0
val computedVersionCode = 34 + ghRunNumber
val computedVersionName = "1.$computedVersionCode"
val ghRepoSlug = (System.getenv("GITHUB_REPOSITORY") ?: "").trim()

android {
    namespace = "com.imerologiomorou.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.imerologiomorou.app"
        minSdk = 24
        targetSdk = 36
        versionCode = computedVersionCode
        versionName = computedVersionName
        resValue("string", "github_repo", ghRepoSlug)
    }

    signingConfigs {
        create("appSign") {
            val envPath = System.getenv("SIGNING_KEYSTORE_PATH")
            val ksFile = if (!envPath.isNullOrBlank()) file(envPath) else file("signing/app-release.jks")
            storeFile = ksFile
            storeType = "PKCS12"
            storePassword = System.getenv("SIGNING_STORE_PASSWORD").takeUnless { it.isNullOrBlank() } ?: "ImerologioMorou2027"
            keyAlias = System.getenv("SIGNING_KEY_ALIAS").takeUnless { it.isNullOrBlank() } ?: "imerologio"
            keyPassword = System.getenv("SIGNING_KEY_PASSWORD").takeUnless { it.isNullOrBlank() } ?: "ImerologioMorou2027"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("appSign")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("appSign")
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
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
}
