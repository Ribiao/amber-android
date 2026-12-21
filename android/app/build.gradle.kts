plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.amber.browser"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.ribiao.amber"
        manifestPlaceholders["appName"] = "Amber"
        minSdk = 26
        targetSdk = 36
        versionCode = 76
        versionName = "0.26.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    // Both languages must work offline immediately after a Play install.
    bundle { language { enableSplit = false } }

    buildTypes {
        debug {
            // Exercise storage upgrades in a separate sandbox, including on
            // an emulator that already has the signed release installed.
            val testingStorage = providers.gradleProperty("storageCheck").orNull == "true"
            applicationIdSuffix = if (testingStorage) ".storagecheck" else ".debug"
            manifestPlaceholders["appName"] = if (testingStorage) "Amber Test" else "Amber Debug"
        }
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        compose = true
        aidl = true
    }

    packaging {
        // Compress the large Go runtime for over-the-air distribution.
        // Android extracts it once during installation.
        jniLibs.useLegacyPackaging = true
        resources.excludes += "META-INF/{AL2.0,LGPL2.1}"
    }
}

// Ship the repository license with APKs and app bundles from the same source.
val licenseDir = layout.buildDirectory.dir("generated/amberLicenseAssets")
val licenseAssets = tasks.register<Sync>("syncLicenseAssets") {
    from(rootProject.file("../LICENSE"))
    rename("LICENSE", "LICENSE-amber.txt")
    into(licenseDir)
}
android.sourceSets.getByName("main").assets.srcDir(licenseDir)

// Native libraries are generated locally, including on the first Studio build.
// Kotlin-only edits should never need to invoke gomobile.
val bridgeSources = rootProject.file("../tunnel")
val mobileAar = layout.projectDirectory.file("libs/amber.aar")
val sdkDir = androidComponents.sdkComponents.sdkDirectory
val buildMobileBridge = tasks.register<Exec>("buildMobileBridge") {
    group = "build"
    description = "Build the NetBird and Tailscale bridge for Android ARM64"
    workingDir(bridgeSources)
    commandLine("bash", "./build-android.sh")
    environment("JAVA_HOME", System.getProperty("java.home"))
    environment("ANDROID_HOME", sdkDir.get().asFile.absolutePath)
    inputs.files(fileTree(bridgeSources) {
        include("go.mod", "go.sum", "proxy/*.go", "build-android.sh")
        include("mobile/*.go", "engines/**/*.go", "linkinfo/*.go", "android-overlay/*.go.txt")
        exclude("**/*_test.go")
    })
    inputs.file(rootProject.file("../scripts/env.sh"))
    outputs.file(mobileAar)
    outputs.file(layout.projectDirectory.file("libs/amber-sources.jar"))
}

tasks.named("preBuild") { dependsOn(buildMobileBridge, licenseAssets) }

dependencies {
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    implementation(files(mobileAar).builtBy(buildMobileBridge))
    implementation(platform("androidx.compose:compose-bom:2025.05.01"))
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.webkit:webkit:1.14.0")
    implementation("androidx.graphics:graphics-path:1.1.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
