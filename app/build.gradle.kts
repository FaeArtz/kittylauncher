import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Der Schlüssel für Veröffentlichungen liegt außerhalb des Repos; keystore.properties nennt Datei und Passwort
val keystore = Properties().apply { rootProject.file("keystore.properties").takeIf { it.isFile }?.inputStream()?.use(::load) }

// -Pfoss: die Fassung für F-Droid, ohne den eigenen Update-Knopf und dessen Recht (dort aktualisiert der Store)
val foss = providers.gradleProperty("foss").isPresent

android {
    namespace = "art.faeartz.kittylauncher"
    compileSdk = 36
    ndkVersion = "30.0.16248370"

    defaultConfig {
        applicationId = "art.faeartz.kittylauncher"
        minSdk = 29
        targetSdk = 36
        versionCode = 16
        versionName = "0.1.0-beta.15"
        ndk { abiFilters += "arm64-v8a" }
        buildConfigField("boolean", "SELF_UPDATE", "${!foss}")
    }

    signingConfigs {
        if (keystore.isNotEmpty()) create("release") {
            storeFile = file(keystore.getProperty("storeFile"))
            storePassword = keystore.getProperty("storePassword")
            keyAlias = keystore.getProperty("keyAlias")
            keyPassword = keystore.getProperty("storePassword")
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // Schnell wie release, aber mit dem Debug-Schlüssel: geht als Update über die Debug-App, Daten bleiben
        create("fast") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    // Der Block ist für Google verschlüsselt, sonst kann niemand hineinsehen; F-Droid lehnt ihn ab
    dependenciesInfo { includeInApk = false; includeInBundle = false }
    // Der Adreno-Treiber ist ein fertiges Programm (scripts/build-turnip.sh), das baut F-Droid nicht mit
    if (foss) androidResources.ignoreAssetsPattern = "!gpu:" + (androidResources.ignoreAssetsPattern ?: "!.svn:!.git:!.ds_store:!*.scc:.*:!CVS:!thumbs.db:!picasa.ini:!*~")
    if (foss) sourceSets.getByName("release").manifest.srcFile("src/foss/AndroidManifest.xml")
    packaging { jniLibs { useLegacyPackaging = true } }
}

// proot (C, Termux) nur bauen, wenn es fehlt; scripts/fetch-proot.sh neu laufen lassen nach Patch-Änderungen.
val buildProot by tasks.registering(Exec::class) {
    workingDir = rootProject.projectDir
    commandLine("bash", "scripts/fetch-proot.sh")
    onlyIf { !rootProject.file("app/src/main/jniLibs/arm64-v8a/libproot.so").exists() }
}

// Spracherkennung ohne Netz (whisper.cpp), wie proot nur bauen, wenn sie fehlt oder sich native/speech geändert hat.
val buildSpeech by tasks.registering(Exec::class) {
    workingDir = rootProject.projectDir
    inputs.files(fileTree(rootProject.file("native/speech")), rootProject.file("scripts/fetch-whisper.sh"))
    outputs.files(listOf("kitty_speech", "kitty_speech_v82").map { rootProject.file("app/src/main/jniLibs/arm64-v8a/lib$it.so") })
    commandLine("bash", "scripts/fetch-whisper.sh")
}

// Rust-Kern vor jedem Build bauen, damit die APK nie eine alte .so mitnimmt.
val buildNative by tasks.registering(Exec::class) {
    val profile = if (gradle.startParameter.taskNames.any { it.contains("Release", true) || it.contains("Fast", true) }) "release" else "debug"
    workingDir = rootProject.projectDir
    commandLine("bash", "scripts/build-native.sh", profile)
}
buildSpeech { mustRunAfter(buildProot) }
buildNative { mustRunAfter(buildProot, buildSpeech) }
tasks.named("preBuild") { dependsOn(buildProot, buildSpeech, buildNative) }

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    // Linux-App-Icons sind oft SVG
    implementation("com.caverock:androidsvg-aar:1.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    testImplementation("junit:junit:4.13.2")
    // org.json ist in Unit-Tests nur ein Android-Stub; die echte Bibliothek für die Widget-Tests
    testImplementation("org.json:json:20240303")
}
