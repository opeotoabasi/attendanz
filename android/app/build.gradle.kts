import groovy.json.JsonSlurper

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

fun prop(name: String): String = (project.findProperty(name) as String?) ?: error("missing $name")

/**
 * The Firebase project that carries notices (ADR 0022), from app/google-services.json, which is
 * not in the repo. Without the file, or without [packageName] in it, the values are empty and the
 * app hides everything about notices. Read here instead of with Google's plugin, which fails the
 * build when the file is missing.
 */
fun firebaseFields(packageName: String): Map<String, String> {
    val empty = listOf("FCM_APP_ID", "FCM_PROJECT_ID", "FCM_SENDER_ID", "FCM_API_KEY").associateWith { "" }
    val file = file("google-services.json").takeIf { it.exists() } ?: return empty
    val root = JsonSlurper().parse(file) as Map<*, *>
    val project = root["project_info"] as Map<*, *>
    val client = (root["client"] as List<*>).map { it as Map<*, *> }.firstOrNull {
        val info = it["client_info"] as Map<*, *>
        (info["android_client_info"] as? Map<*, *>)?.get("package_name") == packageName
    } ?: return empty
    return mapOf(
        "FCM_APP_ID" to (client["client_info"] as Map<*, *>)["mobilesdk_app_id"].toString(),
        "FCM_PROJECT_ID" to project["project_id"].toString(),
        "FCM_SENDER_ID" to project["project_number"].toString(),
        "FCM_API_KEY" to ((client["api_key"] as List<*>).first() as Map<*, *>)["current_key"].toString(),
    )
}

android {
    namespace = "dev.attendanz.app"
    compileSdk {
        // 37.2: needed by the current Compose libraries. targetSdk stays 37.
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        // The final id (ADR 0039). Once the app is on Play it can never change.
        applicationId = "ng.com.attendanz.app" // the Kotlin namespace above stays dev.attendanz.app (ADR 0039)
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.2.0"
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            // The sound test.
            buildConfigField("boolean", "TEST_TOOLS", "true")
            buildConfigField("String", "API_BASE_URL", "\"${prop("attendanz.apiBaseUrl.debug")}\"")
            firebaseFields("ng.com.attendanz.app.debug").forEach { (k, v) -> buildConfigField("String", k, "\"$v\"") }
        }
        // The debug app for real phones: the same id, signature, server and tools, but not
        // debuggable, because Android runs debuggable apps several times slower. Build with
        // :app:assemblePilot; it updates an installed debug app in place.
        create("pilot") {
            initWith(getByName("debug"))
            isDebuggable = false
            matchingFallbacks += "release"
        }
        release {
            buildConfigField("boolean", "TEST_TOOLS", "false")
            buildConfigField("String", "API_BASE_URL", "\"${prop("attendanz.apiBaseUrl.release")}\"")
            firebaseFields("ng.com.attendanz.app").forEach { (k, v) -> buildConfigField("String", k, "\"$v\"") }
            optimization {
                enable = true
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // Plain HTTP to this phone's own loopback address, as in debug.
    sourceSets.getByName("pilot").res.directories.add("src/debug/res")
    // The font and icon licences travel with the app; About shows them.
    sourceSets.getByName("main").assets.directories.add("../licenses")
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
    lint {
        warningsAsErrors = false
        abortOnError = true
        checkDependencies = true
    }
}

kotlin {
    compilerOptions {
        allWarningsAsErrors.set(true)
    }
}

// Opt-in end-to-end test against a live backend (see EndToEndTest). Screenshots (ScreenshotTest)
// are only written with -Proborazzi.test.record=true.
tasks.withType<Test>().configureEach {
    (project.findProperty("roborazzi.test.record") as String?)?.let { systemProperty("roborazzi.test.record", it) }
    for (key in listOf("attendanz.e2e.url", "attendanz.e2e.log", "attendanz.e2e.backend")) {
        (project.findProperty(key) as String?)?.let { systemProperty(key, it) }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(project(":core"))

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.retrofit)
    implementation(libs.retrofit.kotlinx.serialization)
    implementation(libs.okhttp)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.biometric)
    implementation(libs.firebase.messaging)
    implementation(libs.zxing.core)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

// Every pilot build becomes the one the download page offers (backend api/download.py).
val publishApk = tasks.register<Copy>("publishApk") {
    dependsOn("packagePilot")
    from(layout.buildDirectory.file("outputs/apk/pilot/app-pilot.apk"))
    into(rootProject.layout.projectDirectory.dir("../dist"))
    rename { "attendanz.apk" }
}
tasks.matching { it.name == "assemblePilot" }.configureEach { finalizedBy(publishApk) }
