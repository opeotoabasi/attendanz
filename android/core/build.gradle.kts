// Plain Kotlin, no Android: tokens, advert, signed bytes and check-in logic. Tested on the
// JVM against the same shared vectors as the backend (docs/test-vectors/).
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.android.lint)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        allWarningsAsErrors.set(true)
    }
}

dependencies {
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

tasks.test {
    val vectors = rootProject.layout.projectDirectory.dir("../docs/test-vectors")
    inputs.dir(vectors)
    systemProperty("attendanz.vectors", vectors.asFile.absolutePath)
}
