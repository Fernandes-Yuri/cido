import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "br.com.cido"
    compileSdk = libs.versions.compileSdk.get().toInt()

    val preinstalledNdkVersion = listOfNotNull(
        System.getenv("ANDROID_HOME"),
        System.getenv("ANDROID_SDK_ROOT"),
    ).firstNotNullOfOrNull { sdkPath ->
        file("$sdkPath/ndk").listFiles()
            ?.filter { it.isDirectory && it.name.firstOrNull()?.isDigit() == true }
            ?.maxByOrNull { it.name }
            ?.name
    }
    if (preinstalledNdkVersion != null) {
        ndkVersion = preinstalledNdkVersion
    }

    defaultConfig {
        applicationId = "br.com.cido"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = libs.versions.appVersionCode.get().toInt()
        versionName = libs.versions.appVersionName.get()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("boolean", "ALLOW_SCREENSHOT_CAPTURE", "false")
    }

    val cidoKeystorePath = System.getenv("CIDO_KEYSTORE_PATH")
    val cidoKeystorePassword = System.getenv("CIDO_KEYSTORE_PASSWORD")
    val cidoKeyAlias = System.getenv("CIDO_KEY_ALIAS")
    val cidoKeyPassword = System.getenv("CIDO_KEY_PASSWORD")
    val hasReleaseSigning = !cidoKeystorePath.isNullOrBlank() &&
        !cidoKeystorePassword.isNullOrBlank() &&
        !cidoKeyAlias.isNullOrBlank() &&
        !cidoKeyPassword.isNullOrBlank() &&
        file(cidoKeystorePath).exists()

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(cidoKeystorePath!!)
                storePassword = cidoKeystorePassword
                keyAlias = cidoKeyAlias
                keyPassword = cidoKeyPassword
            }
        }
    }

    buildTypes {
        getByName("debug") {
            buildConfigField("boolean", "ALLOW_SCREENSHOT_CAPTURE", "false")
        }
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            ndk {
                debugSymbolLevel = "SYMBOL_TABLE"
            }
            buildConfigField("boolean", "ALLOW_SCREENSHOT_CAPTURE", "false")
        }
        create("ftlCapture") {
            initWith(getByName("debug"))
            matchingFallbacks += listOf("debug")
            buildConfigField("boolean", "ALLOW_SCREENSHOT_CAPTURE", "true")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.androidx.work.runtime.ktx)
    implementation(project(":core:domain"))
    implementation(project(":core:data"))
    implementation(project(":core:vault"))
    implementation(project(":core:designsystem"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.savedstate)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.mlkit.text.recognition)
    implementation(libs.mlkit.barcode.scanning)
    // Optional opt-in Google Drive (drive.appdata) OAuth isolated strictly inside :app.
    implementation(libs.play.services.auth)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
