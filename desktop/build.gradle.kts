import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.net.URI
import java.security.MessageDigest

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

/**
 * Версия приложения — из одного места: APP_VERSION в app/build.gradle.kts (её же берёт Android).
 * CI может переопределить номер через -Pnova.desktopVersion. Раньше здесь стояло «2.13.0» по умолчанию:
 * установленная 3.6.0 считала себя 2.13.0 и предлагала обновиться до самой себя — замкнутый круг.
 */
val appVersion: String = providers.gradleProperty("nova.desktopVersion").orNull
    ?: rootProject.file("app/build.gradle.kts")
        .takeIf { it.isFile }
        ?.readText()
        ?.let { Regex("""val APP_VERSION = "([^"]+)"""").find(it)?.groupValues?.get(1) }
    ?: "0.0.0"

/** Номер версии для установщика: только цифры «X.Y.Z» (так требует MSI); «2.9.0-beta.1» → «2.9.0». */
val desktopVersion = appVersion.substringBefore('-')

/**
 * Коммит сборки: по нему видно, какая именно сборка установлена у человека.
 * Без него «версия 2.13.0» не отличить от старой копии Nova, которая осталась на компьютере.
 */
val buildCommit: String = System.getenv("GITHUB_SHA")?.take(7)?.takeIf { it.isNotBlank() }
    ?: runCatching {
        val proc = ProcessBuilder("git", "rev-parse", "--short", "HEAD")
            .directory(rootProject.projectDir)
            .redirectErrorStream(true)
            .start()
        val out = proc.inputStream.bufferedReader().readText().trim()
        if (proc.waitFor() == 0) out.takeIf { it.isNotBlank() } else null
    }.getOrNull()
    ?: ""

/** Версия в ресурсы: её показывает «О программе» и по ней ищутся обновления. */
val versionResourceDir = layout.buildDirectory.dir("generated/version-resources").get().asFile
val writeVersionResource = tasks.register("writeVersionResource") {
    description = "Записывает версию приложения в ресурсы (ai/nova/desktop/version.properties)"
    val out = File(versionResourceDir, "ai/nova/desktop/version.properties")
    val supabaseOut = File(versionResourceDir, "ai/nova/desktop/supabase.properties")
    inputs.property("version", appVersion)
    inputs.property("commit", buildCommit)
    inputs.property("supabaseUrl", supabaseUrl)
    inputs.property("supabaseKey", supabaseAnonKey)
    outputs.file(out)
    outputs.file(supabaseOut)
    doLast {
        out.parentFile.mkdirs()
        // Только латиница и цифры: файл читается как ISO-8859-1.
        out.writeText("version=$appVersion\ncommit=$buildCommit\n")
        supabaseOut.writeText("url=$supabaseUrl\nkey=$supabaseAnonKey\n")
    }
}

/**
 * Адрес и публичный ключ Supabase — те же, что у Android-клиента: по умолчанию из gradle.properties,
 * переопределяются переменными окружения SUPABASE_URL / SUPABASE_ANON_KEY (CI) или -P.
 */
fun property(name: String): String =
    (System.getenv(name) ?: providers.gradleProperty(name).orNull ?: "").trim()

val supabaseUrl: String = property("SUPABASE_URL").ifEmpty { property("nova.supabaseUrl") }
val supabaseAnonKey: String = property("SUPABASE_ANON_KEY").ifEmpty { property("nova.supabaseKey") }

sourceSets.named("main") { resources.srcDir(files(versionResourceDir).builtBy(writeVersionResource)) }

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

// Встроенный «Голос Нова»: офлайн-синтез sherpa-onnx (Apache-2.0) — тот же движок и те же голоса, что на телефоне.
// Java API и библиотеки для Windows x64 берутся из официального релиза sherpa-onnx один раз и лежат в desktop/libs.
val sherpaVersion = "1.13.8"
// Контрольные суммы закреплены: подменённый или повреждённый файл сборка не примет.
val sherpaChecksums = mapOf(
    "sherpa-onnx-jvm-$sherpaVersion.jar" to "77b7b047fade4eadada96b568eb92615049aaf1dc317c7244e46c1ea38b9a63b",
    "sherpa-onnx-native-lib-win-x64-$sherpaVersion.jar" to "33fbdbd5410e9ba9bdda94aa164ec8f7825bb49246420d8ce9bdd88219d97039",
)
val sherpaJars = sherpaChecksums.keys.toList()
val sherpaDir: File = file("libs")
sherpaJars.forEach { name ->
    val jar = File(sherpaDir, name)
    if (!jar.exists()) {
        sherpaDir.mkdirs()
        val tmp = File(jar.path + ".part")
        logger.lifecycle("Скачиваю $name…")
        URI("https://github.com/k2-fsa/sherpa-onnx/releases/download/v$sherpaVersion/$name").toURL().openStream().use { input ->
            tmp.outputStream().use { input.copyTo(it) }
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
        if (digest != sherpaChecksums.getValue(name)) {
            tmp.delete()
            throw GradleException("$name: неверная контрольная сумма $digest")
        }
        tmp.renameTo(jar)
    }
}

dependencies {
    implementation(project(":core"))
    implementation(files(sherpaJars.map { File(sherpaDir, it) }))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation(libs.sqldelight.sqlite.driver)
    implementation(libs.ktor.client.java)
    implementation(libs.kotlinx.coroutines.swing)
    // Распознавание речи без интернета (те же модели Vosk, что на телефоне) и шифрование ключей средствами Windows (DPAPI).
    implementation(libs.vosk.desktop)
    implementation(libs.jna)
    implementation(libs.jna.platform)

    testImplementation(libs.kotlin.test)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

tasks.test {
    testLogging {
        events("failed")
        showStandardStreams = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

/**
 * MSI с русским мастером установки (Windows).
 *
 * Штатная :desktop:packageMsi собирает окна по-английски: Gradle-плагин Compose передаёт jpackage
 * собственный --resource-dir и очищает его, поэтому переводы из desktop/packaging/windows туда не попадают.
 * Здесь MSI собирается отдельным вызовом jpackage поверх готового образа приложения.
 */
tasks.register<Exec>("packageMsiRu") {
    group = "compose desktop"
    description = "Собирает MSI с русским установщиком (только Windows)"
    dependsOn("createDistributable")
    onlyIf { System.getProperty("os.name").orEmpty().startsWith("Windows") }
    workingDir = rootProject.projectDir
    commandLine(
        "powershell.exe", "-NoLogo", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass",
        "-File", "scripts/package-windows-msi.ps1", "-Version", desktopVersion,
    )
}

compose.desktop {
    application {
        mainClass = "ai.nova.desktop.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe)
            packageName = "Nova"
            packageVersion = desktopVersion
            // Метаданные установщика — латиницей: WiX без настройки кодовой страницы не принимает кириллицу.
            description = "Nova personal assistant"
            // Издатель в установщике и «Программах и компонентах».
            vendor = "aibro"
            // Кириллица в командах и ответах: JNA (Vosk) и файлы читаются как UTF-8, а не как ANSI-кодовая страница.
            jvmArgs += listOf(
                "-Dfile.encoding=UTF-8",
                "-Djna.encoding=UTF-8",
                "-Dsun.stdout.encoding=UTF-8",
                "-Dsun.stderr.encoding=UTF-8",
            )
            // java.sql — SQLite, jdk.crypto.ec — HTTPS к AI, java.desktop — микрофон и трей, jdk.unsupported — JNA (Vosk, DPAPI).
            modules("java.sql", "jdk.crypto.ec", "java.net.http", "java.desktop", "jdk.unsupported", "java.naming")
            // Модель речи кладётся сюда в CI (scripts/fetch-vosk-model.sh) и попадает в установщик.
            appResourcesRootDir.set(project.layout.projectDirectory.dir("resources"))
            windows {
                // Значок программы, ярлыка и «Установка и удаление программ» — тот же, что на телефоне.
                iconFile.set(project.file("src/main/resources/icons/nova.ico"))
                menu = true
                menuGroup = "Nova"
                shortcut = true
                dirChooser = true
                perUserInstall = true
                // Постоянный идентификатор: новая версия ставится поверх старой, а не рядом.
                upgradeUuid = "6f1c2b8e-4c1a-4f5e-9d2b-7a3e0c5d8b41"
            }
        }
    }
}
