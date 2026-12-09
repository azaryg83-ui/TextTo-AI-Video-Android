plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "ro.azaryg.texttoaivideo"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "ro.azaryg.texttoaivideo"
        minSdk = 26
        targetSdk = 37
        versionCode = 35
        versionName = "0.1.0-alpha35"
        ndkVersion = "27.1.12297006"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Use the same persistent debug identity for every CI APK. If a developer
    // has no persistent key locally, retain AGP's normal debug signing behavior.
    val persistentDebugKeystore = file("${System.getProperty("user.home")}/.android/debug.keystore")
    if (persistentDebugKeystore.exists()) {
        signingConfigs {
            create("persistentDebug") {
                storeFile = persistentDebugKeystore
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    buildTypes {
        getByName("debug") {
            if (persistentDebugKeystore.exists()) {
                signingConfig = signingConfigs.getByName("persistentDebug")
            }
        }
    }

    buildFeatures { compose = true }
    packaging { jniLibs { useLegacyPackaging = true } }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)
    androidTestImplementation(composeBom)
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.media3:media3-transformer:1.11.1")
    implementation("androidx.media3:media3-effect:1.11.1")
    implementation("androidx.media3:media3-common:1.11.1")
    implementation("com.google.mediapipe:tasks-vision-image-generator:0.10.26.1")
    testImplementation("junit:junit:4.13.2")
    debugImplementation("androidx.compose.ui:ui-tooling")
}


val compileVulkanComputeShader by tasks.registering(Exec::class) {
    val shaderSource = layout.projectDirectory.file("src/main/shaders/compute_smoke.comp")
    val shaderOutput = layout.projectDirectory.file("src/main/assets/compute_smoke.spv")
    inputs.file(shaderSource)
    outputs.file(shaderOutput)
    doFirst {
        shaderOutput.asFile.parentFile.mkdirs()
    }
    commandLine(
        "glslangValidator",
        "-V",
        shaderSource.asFile.absolutePath,
        "-o",
        shaderOutput.asFile.absolutePath
    )
}

tasks.named("preBuild").configure {
    dependsOn(compileVulkanComputeShader)
}
