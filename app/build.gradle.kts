plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "dev.asciiwall"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.asciiwall"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
}

val rustTargets = listOf("arm64-v8a", "armeabi-v7a", "x86_64")
tasks.register("buildRustAndroid") {
    val nativeDir = rootProject.file("native")
    val outputDir = layout.projectDirectory.dir("src/main/jniLibs").asFile
    doLast {
        val pathEntries = (System.getenv("PATH") ?: "").split(File.pathSeparator)
        val cargoNdk = pathEntries
            .map { File(it, if (System.getProperty("os.name").startsWith("Windows")) "cargo-ndk.exe" else "cargo-ndk") }
            .firstOrNull { it.isFile }
        if (cargoNdk == null) {
            logger.warn("cargo-ndk not found; building with the Kotlin fallback (Rust acceleration disabled).")
            return@doLast
        }
        exec {
            workingDir = nativeDir
            commandLine(
                cargoNdk.absolutePath,
                "-o", outputDir.absolutePath,
                *rustTargets.flatMap { listOf("-t", it) }.toTypedArray(),
                "build", "--release",
            )
        }
    }
}
tasks.named("preBuild").configure {
    dependsOn("buildRustAndroid")
}

dependencies {
    val bom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(bom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
}
