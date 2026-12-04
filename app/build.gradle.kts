import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.security.MessageDigest

plugins {
    id("com.android.application")
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

/**
 * Конфигурация берётся из переменных окружения (GitHub Secrets / Variables)
 * или из gradle-свойств (-P). В репозитории секретов нет.
 */
fun config(name: String): String =
    (System.getenv(name) ?: providers.gradleProperty(name).orNull ?: "").trim()

/**
 * Адрес и публичный ключ Supabase. Значения по умолчанию лежат в gradle.properties (проект «из коробки»),
 * переменные окружения и -P позволяют собрать клиент под другой проект.
 */
val supabaseUrl: String = config("SUPABASE_URL").ifEmpty { config("nova.supabaseUrl") }
val supabaseAnonKey: String = config("SUPABASE_ANON_KEY").ifEmpty { config("nova.supabaseKey") }

fun String.asBuildConfigString(): String =
    "\"" + replace("\\", "\\\\").replace("\"", "\\\"") + "\""

/** Текущая версия приложения (релиз может передать свою через NOVA_VERSION_NAME). */
val APP_VERSION = "3.10.0"

// Офлайн-модель для разговора: llama.cpp (MIT), фиксированная версия. Исходники скачиваются при сборке
// и проверяются по sha256 — в репозиторий они не попадают.
val llamaVersion = "0.5.0"
val llamaSha256 = "fef9ed754f4e031fb5c663c29260feda4ebc241abb68d64a81c0f1df5f1748e2"
val llamaTarball: File = file("libs/llama.cpp-$llamaVersion.tar.gz")
val llamaSrcDir: File = layout.buildDirectory.dir("llama.cpp-$llamaVersion").get().asFile
if (!llamaTarball.exists()) {
    llamaTarball.parentFile.mkdirs()
    val tmp = File(llamaTarball.path + ".part")
    logger.lifecycle("Скачиваю llama.cpp $llamaVersion…")
    uri("https://github.com/ggml-org/llama.cpp/archive/refs/tags/v$llamaVersion.tar.gz").toURL().openStream().use { input -> tmp.outputStream().use { input.copyTo(it) } }
    val digest = MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
    if (digest != llamaSha256) {
        tmp.delete()
        throw GradleException("llama.cpp: неверная контрольная сумма $digest")
    }
    tmp.renameTo(llamaTarball)
}
val prepareLlamaSources by tasks.registering(Sync::class) {
    from(tarTree(resources.gzip(llamaTarball))) {
        // Убираем верхнюю папку архива «llama.cpp-0.5.0/».
        eachFile { relativePath = RelativePath(true, *relativePath.segments.drop(1).toTypedArray()) }
        includeEmptyDirs = false
    }
    into(llamaSrcDir)
}
tasks.matching { it.name.startsWith("configureCMake") || it.name.startsWith("buildCMake") }.configureEach { dependsOn(prepareLlamaSources) }

/**
 * Превью-сборка для проверки на телефоне рядом с установленным релизом: другой пакет и подпись debug,
 * поэтому ставится отдельно, не задевая данные и настройки основной Новы.
 * Включается только флагом: ./gradlew :app:assembleDebug -Pnova.preview=true
 */
val previewBuild = project.findProperty("nova.preview") == "true"

val releaseKeystoreFile = config("NOVA_KEYSTORE_FILE")
val hasReleaseSigning = releaseKeystoreFile.isNotEmpty() && file(releaseKeystoreFile).exists()
// В релизном workflow без ключа подписи APK не собирается вовсе: раньше он молча подписывался debug-ключом,
// и такой APK публиковался. Пароль debug-ключа знают все, значит подделку поставили бы поверх Нова.
val requireReleaseSigning = project.findProperty("nova.requireSigning") == "true"

android {
    namespace = "ai.nova.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "ai.nova.app"
        // Название на телефоне: у превью своё, чтобы не путать с основной Новой.
        manifestPlaceholders["appLabel"] = if (previewBuild) "Нова превью" else "@string/app_name"
        if (previewBuild) applicationIdSuffix = ".preview"
        minSdk = 24
        targetSdk = 35
        // Код версии выводится из номера (1.3.0 → 10300): новые релизы всегда ставятся поверх старых.
        versionName = config("NOVA_VERSION_NAME").ifEmpty { APP_VERSION }
        versionCode = versionName!!.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
            .let { (it.getOrElse(0) { 0 } * 10000) + (it.getOrElse(1) { 0 } * 100) + it.getOrElse(2) { 0 } }
        // Откуда приложение проверяет обновления (в CI — текущий репозиторий).
        buildConfigField("String", "UPDATE_REPO", config("GITHUB_REPOSITORY").ifEmpty { "aibro-ctrl/Nova" }.asBuildConfigString())

        buildConfigField("String", "SUPABASE_URL", supabaseUrl.asBuildConfigString())
        buildConfigField("String", "SUPABASE_ANON_KEY", supabaseAnonKey.asBuildConfigString())

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables { useSupportLibrary = true }
        // Телефоны — ARM; без x86-библиотек APK заметно меньше.
        // Для проверки на эмуляторе CI (x86_64) — отдельный флаг; релиз собирается только под ARM.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") + (if (project.findProperty("nova.emulator") == "true") listOf("x86_64") else emptyList()) }
        // Офлайн-модель (llama.cpp) — только для 64-битных телефонов: на 32-битных она слишком медленная.
        externalNativeBuild {
            cmake {
                abiFilters += listOf("arm64-v8a")
                arguments += listOf("-DLLAMA_SRC=${llamaSrcDir.absolutePath}", "-DCMAKE_BUILD_TYPE=Release")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // Офлайн-модель речи (scripts/fetch-vosk-model.sh) встраивается в APK, если скачана.
    sourceSets.getByName("main").assets.srcDir("vosk-assets")

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseKeystoreFile)
                storePassword = config("NOVA_KEYSTORE_PASSWORD")
                keyAlias = config("NOVA_KEY_ALIAS")
                keyPassword = config("NOVA_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            // Без суффикса пакета: статические ярлыки (res/xml/shortcuts.xml) указывают на ai.nova.app.
            versionNameSuffix = "-debug"
            // Если в CI передан постоянный ключ — подписываем им и debug-сборку,
            // чтобы обновления ставились поверх без потери данных.
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("release")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = when {
                hasReleaseSigning -> signingConfigs.getByName("release")
                requireReleaseSigning -> throw GradleException(
                    "Нет ключа подписи: NOVA_KEYSTORE_FILE пуст или файл не найден. " +
                        "Релиз нельзя подписывать debug-ключом — см. docs/SIGNING.md.",
                )
                else -> signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        // java.time и другие API Java 8+ на Android 7 (24–25) — через desugaring.
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/INDEX.LIST",
                "/META-INF/io.netty.versions.properties",
                "META-INF/versions/9/previous-compilation-data.bin",
            )
        }
        jniLibs {
            // Нативные библиотеки сжимаются в APK (синтезатор речи весит десятки мегабайт) —
            // так обновление скачивается быстрее; при установке Android распаковывает их сам.
            useLegacyPackaging = true
        }
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = true
        warningsAsErrors = false
        disable += setOf("MissingTranslation", "GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// Встроенный «Голос Нова»: офлайн-синтез sherpa-onnx (Apache-2.0). Библиотека берётся из служебного релиза
// voices-v1 этого репозитория (туда её выкладывает .github/workflows/voices.yml) и проверяется по sha256.
val sherpaVersion = "1.13.8"
val sherpaSha256 = "633c24321e06b1fe79feafa03ea16cbc0f8a286641e2da3559bac91bdb13bd96"
val sherpaAar: File = file("libs/sherpa-onnx-$sherpaVersion.aar")
if (!sherpaAar.exists()) {
    sherpaAar.parentFile.mkdirs()
    val tmp = File(sherpaAar.path + ".part")
    val url = "https://github.com/Lucky2356/loli_ai/releases/download/voices-v1/sherpa-onnx.aar"
    logger.lifecycle("Скачиваю sherpa-onnx $sherpaVersion…")
    uri(url).toURL().openStream().use { input -> tmp.outputStream().use { input.copyTo(it) } }
    val digest = MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
    if (digest != sherpaSha256) {
        tmp.delete()
        throw GradleException("sherpa-onnx.aar: неверная контрольная сумма $digest")
    }
    tmp.renameTo(sherpaAar)
}

dependencies {
    implementation(project(":core"))
    implementation(files(sherpaAar))

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.ktor.client.android)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.datastore.preferences)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.camera.core)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)
    implementation(libs.compose.material.icons.extended)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.sqldelight.android.driver)
    implementation(libs.sqlcipher.android)
    implementation(libs.androidx.sqlite)

    implementation(libs.vosk.android)
    // Системный доступ через Shizuku (отладка по Wi-Fi): ассистент по умолчанию и спецвозможности на прошивках с ограничениями.
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    implementation(libs.jna) { artifact { type = "aar" } }

    coreLibraryDesugaring(libs.desugar.jdk.libs)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.rules)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlinx.coroutines.test)
}
