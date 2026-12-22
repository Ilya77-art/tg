plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.roborazzi)
}

// Тестовый APK с собственной областью данных можно установить рядом с основной версией.
val porciaPreview = providers.gradleProperty("porciaPreview").isPresent
android {
    namespace = "app.porcia"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "app.porcia"
        minSdk = 28
        targetSdk = 36
        versionCode = 27
        versionName = "3.2"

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

    if (porciaPreview) sourceSets.getByName("debug").res.srcDir("src/preview/res")
    buildTypes {
        debug {
            if (porciaPreview) {
                applicationIdSuffix = ".preview32"
                versionNameSuffix = "-preview"
            }
        }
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
    implementation(libs.onnxruntime.android)
    implementation(libs.xz)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.coil.compose)
    implementation(libs.androidx.exifinterface)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    // Та же модель чтения состава в тестах на компьютере (тот же Java-интерфейс, библиотеки под Linux).
    testImplementation(libs.onnxruntime.jvm)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.androidx.test.core)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}

/**
 * Release сжимается R8, а тесты идут на несжатом коде, поэтому то, что нативные библиотеки ищут по имени,
 * может пропасть только в release, и тесты этого не заметят. Так в 2.3 пропали конструкторы
 * ONNX Runtime. Проверка: в этих библиотеках R8 не должен удалять ничего, кроме пустых статических
 * инициализаторов. Иначе сборка release останавливается со списком удалённого.
 */
val checkNativeKeeps by tasks.registering {
    val usage = layout.buildDirectory.file("outputs/mapping/release/usage.txt")
    doLast {
        val file = usage.get().asFile
        if (!file.exists()) return@doLast
        val guarded = listOf(
            "ai.onnxruntime.", "com.google.mediapipe.", "com.google.ai.edge.litert.", "org.tensorflow.lite.",
            "com.google.mlkit.",
        )
        val removed = mutableListOf<String>()
        var owner: String? = null
        file.forEachLine { line ->
            if (!line.startsWith(" ")) {
                val name = line.trim().removeSuffix(":")
                owner = name.takeIf { n -> guarded.any { n.startsWith(it) } }
                if (owner != null && !line.trimEnd().endsWith(":")) removed += name
            } else if (owner != null && line.trim() != "static void <clinit>()") {
                removed += "$owner: ${line.trim()}"
            }
        }
        if (removed.isNotEmpty()) {
            throw GradleException(
                "R8 удалил то, что нужно нативным библиотекам (добавьте -keep в proguard-rules.pro):\n" +
                    removed.take(30).joinToString("\n"),
            )
        }
    }
}

tasks.matching { it.name == "minifyReleaseWithR8" }.configureEach { finalizedBy(checkNativeKeeps) }

/** Проверяем исходные строки до упаковки. В боевом парсере битые строки могут пропускаться. */
val checkFoodCatalog by tasks.registering {
    val catalogs = listOf("foods.tsv", "fooddb.tsv").map { layout.projectDirectory.file("src/main/assets/$it") }
    inputs.files(catalogs)
    doLast {
        val ids = mutableSetOf<String>()
        val errors = mutableListOf<String>()
        catalogs.forEachIndexed { index, asset ->
            val file = asset.asFile
            val start = 2 + index // В большой базе перед КБЖУ есть название на английском.
            val initial = ids.size
            file.forEachLine { row ->
                if (row.isBlank() || row.startsWith("#")) return@forEachLine
                val c = row.split('\t')
                try {
                    require(c.size >= start + 5 && c[0].isNotBlank() && ids.add(c[0])) { "Столбцы или повтор id" }
                    require(c[1].isNotBlank() && !c[1].contains("браконьер", ignoreCase = true)) { "Проверьте перевод" }
                    val values = c.subList(start, start + 5).map(String::toDouble)
                    require(values.all { it.isFinite() && it >= 0 } && values.last() > 0) { "КБЖУ или масса порции" }
                    require(values.subList(1, 4).all { it <= 100 }) { "БЖУ на 100 г" }
                    val micros = mutableMapOf<String, Double>()
                    c.getOrNull(8).orEmpty().split(';').filter(String::isNotBlank).forEach { field ->
                        val key = field.substringBefore('=')
                        val v = field.substringAfter('=', "").toDouble()
                        require(key.isNotBlank() && v.isFinite() && v >= 0 && micros.put(key, v) == null) { "Нутриент $key" }
                    }
                    // На 100 г допускаем до 1 г расхождения из-за округления и разных источников.
                    require((micros["sug"] ?: 0.0) <= values[3] + 1.000001) { "Сахаров больше, чем углеводов" }
                    val acids = listOf("sfa", "mufa", "pufa").sumOf { micros[it] ?: 0.0 }
                    require(acids <= values[2] + 1.000001) { "Сумма жирных кислот больше общего жира" }
                } catch (e: IllegalArgumentException) {
                    errors += "${file.name} ${c.first()}: ${e.message}"
                }
            }
            check(ids.size > initial) { "Пустой справочник ${file.name}" }
        }
        if (errors.isNotEmpty()) throw GradleException(errors.joinToString("\n"))
        logger.lifecycle("Проверено продуктов и блюд: ${ids.size}")
    }
}
tasks.named("preBuild") { dependsOn(checkFoodCatalog) }
