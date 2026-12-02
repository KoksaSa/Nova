import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.sqldelight)
    `java-library`
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        freeCompilerArgs.add("-Xjsr305=strict")
    }
}

sqldelight {
    databases {
        create("NovaDatabase") {
            packageName.set("ai.nova.core.db")
            schemaOutputDirectory.set(file("src/main/sqldelight/databases"))
            verifyMigrations.set(true)
        }
    }
}

// Живой тест шифрования ходит в сеть: на машинах с корпоративным прокси, который подменяет
// сертификаты, нужен системный набор — передаём тестовой JVM то же хранилище, что у Gradle.
tasks.withType<Test>().configureEach {
    System.getProperty("javax.net.ssl.trustStoreType")?.let { systemProperty("javax.net.ssl.trustStoreType", it) }
    System.getProperty("javax.net.ssl.trustStore")?.let { systemProperty("javax.net.ssl.trustStore", it) }
}

dependencies {
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)
    api(libs.ktor.client.core)
    api(libs.sqldelight.coroutines)
    // QR-коды одинаково на телефоне и на компьютере: кодирование связки и разбор кадра камеры.
    api(libs.zxing.core)

    testImplementation(libs.kotlin.test)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.client.mock)
    // Живой тест шифрования (по умолчанию пропускается): нужен настоящий HTTP-клиент.
    testImplementation(libs.ktor.client.java)
    testImplementation(libs.sqldelight.sqlite.driver)
}

tasks.test {
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
