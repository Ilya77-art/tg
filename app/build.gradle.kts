plugins {
    id("com.android.application")
}

android {
    namespace = "com.blockhelper"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.blockhelper"
        // AccessibilityService.takeScreenshot появился в Android 11 (API 30)
        minSdk = 30
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }

    signingConfigs {
        // Общий ключ в репозитории, чтобы новые сборки ставились поверх старых без удаления.
        create("shared") {
            storeFile = file("blockhelper.keystore")
            storePassword = "android"
            keyAlias = "blockhelper"
            keyPassword = "android"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("shared")
        }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("shared")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        // lint-проверки релиза тянут много зависимостей; для этого проекта не нужны
        checkReleaseBuilds = false
        abortOnError = false
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
