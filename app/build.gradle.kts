/**
 * Модель распознавания еды больше 100 МБ, а GitHub не принимает такие файлы: в репозитории она лежит
 * частями (app/models/food_vision.tflite.partNN, см. tools/vision/export_model.py), а в APK — целиком.
 */
abstract class JoinFoodModel : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val parts: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun join() {
        val files = parts.files.sortedBy { it.name }
        check(files.isNotEmpty()) { "Нет частей модели в app/models" }
        val dir = outputDir.get().asFile.resolve("models").apply { mkdirs() }
        dir.resolve("food_vision.tflite").outputStream().buffered().use { out ->
            files.forEach { part -> part.inputStream().use { it.copyTo(out) } }
        }
    }
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.roborazzi)
}

android {
    namespace = "app.porcia"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "app.porcia"
        minSdk = 28
        targetSdk = 36
        versionCode = 15
        versionName = "2.1"

    }

    splits {
        abi {
            // MediaPipe и LiteRT тянут нативные библиотеки. Отдельный APK на архитектуру — каждый меньше 400 МБ.
            // arm64-v8a — все телефоны последних лет, armeabi-v7a — старые 32-битные.
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = false
        }
    }

    buildTypes {
        release {
            // R8 убирает неиспользуемый код (в основном иконки Material): APK меньше в разы.
            // MediaPipe и protobuf ищут классы по именам — их правила в proguard-rules.pro.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    androidResources {
        // MediaPipe и LiteRT читают модели из assets напрямую (mmap), их нельзя сжимать.
        // База штрихкодов (bin) тоже читается через mmap; её блоки и так сжаты.
        noCompress += listOf("tflite", "task", "bin")
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            // DataStore держит один экземпляр на процесс: каждый класс тестов — в своём JVM.
            all { it.forkEvery = 1 }
        }
    }

    packaging {
        // Нативные библиотеки и dex сжаты в APK (система распакует их при установке): так APK меньше на ~30 МБ.
        jniLibs { useLegacyPackaging = true }
        dex { useLegacyPackaging = true }
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/DEPENDENCIES",
                "/META-INF/LICENSE*",
                "/META-INF/NOTICE*",
                "/META-INF/INDEX.LIST",
                "/META-INF/*.kotlin_module",
                "/META-INF/versions/9/OSGI-INF/MANIFEST.MF",
            )
        }
    }
}

val joinFoodModel = tasks.register<JoinFoodModel>("joinFoodModel") {
    parts.from(fileTree("models") { include("food_vision.tflite.part*") })
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(joinFoodModel, JoinFoodModel::outputDir)
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.datastore.preferences)
    implementation(libs.work.runtime)

    implementation(libs.camerax.core)
    implementation(libs.camerax.camera2)
    implementation(libs.camerax.lifecycle)
    implementation(libs.camerax.view)
    implementation(libs.mlkit.barcode)
    implementation(libs.mlkit.text)
    // Gemini Nano через AICore: второе мнение о фото еды, на телефоне и без интернета.
    implementation(libs.mlkit.genai.prompt)
    implementation(libs.mlkit.genai.image.description)

    implementation(libs.mediapipe.tasks.vision)
    implementation(libs.litert)
    implementation(libs.litert.gpu)
    implementation(libs.xz)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.coil.compose)
    implementation(libs.androidx.exifinterface)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.androidx.test.core)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}
