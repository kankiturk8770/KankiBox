plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Release signing comes only from the environment, never from a file in the repository.
val signingStore: String? = System.getenv("KB_KEYSTORE")
val signingPass: String? = System.getenv("KB_KEYSTORE_PASS")
val signingAlias: String? = System.getenv("KB_KEY_ALIAS")
val canSignRelease = !signingStore.isNullOrEmpty() && !signingPass.isNullOrEmpty() && !signingAlias.isNullOrEmpty()
// CI's installable test copy of the release build (R8 and all), signed with the debug key so it
// installs over the debug APK. The release key, when set, always wins; it is never published.
val releaseTestSigning = System.getenv("KB_RELEASE_TEST_SIGNING") == "debug"

android {
    namespace = "app.kankibox"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.kankibox"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "0.1.2"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }

    signingConfigs {
        if (canSignRelease) {
            create("release") {
                storeFile = file(requireNotNull(signingStore))
                storePassword = signingPass
                keyAlias = signingAlias
                keyPassword = signingPass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = when {
                canSignRelease -> signingConfigs.getByName("release")
                releaseTestSigning -> signingConfigs.getByName("debug")
                else -> null
            }
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
        allWarningsAsErrors = true
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    lint {
        warningsAsErrors = false
        abortOnError = true
        checkReleaseBuilds = true
    }
    packaging {
        jniLibs { useLegacyPackaging = false }
        resources { excludes += setOf("META-INF/{AL2.0,LGPL2.1}", "DebugProbesKt.bin") }
    }
    testOptions { unitTests.isReturnDefaultValues = true }
}

// The native core is built by scripts/build-core.sh; a build without it would ship an app that
// cannot connect, so packaging fails instead.
val checkNativeCore by tasks.registering {
    val libs = layout.projectDirectory.dir("src/main/jniLibs")
    doLast {
        val missing = listOf("arm64-v8a", "armeabi-v7a", "x86_64").flatMap { abi ->
            listOf("libconcord.so", "libkankibox.so").map { "$abi/$it" }
        }.filterNot { libs.file(it).asFile.isFile }
        if (missing.isNotEmpty()) {
            throw GradleException("Native core missing (run scripts/build-core.sh): ${missing.joinToString()}")
        }
    }
}
tasks.matching { it.name.startsWith("merge") && it.name.endsWith("JniLibFolders") }.configureEach {
    dependsOn(checkNativeCore)
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.02.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.0")
    implementation("androidx.camera:camera-camera2:1.4.1")
    implementation("androidx.camera:camera-lifecycle:1.4.1")
    implementation("androidx.camera:camera-view:1.4.1")
    implementation("com.google.zxing:core:3.5.3")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}
