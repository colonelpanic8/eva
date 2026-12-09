import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ktlint)
}

val releaseSigningEnvironment =
    mapOf(
        "ANDROID_KEYSTORE_FILE" to providers.environmentVariable("ANDROID_KEYSTORE_FILE").orNull,
        "ANDROID_KEYSTORE_PASSWORD" to providers.environmentVariable("ANDROID_KEYSTORE_PASSWORD").orNull,
        "ANDROID_KEY_ALIAS" to providers.environmentVariable("ANDROID_KEY_ALIAS").orNull,
        "ANDROID_KEY_PASSWORD" to providers.environmentVariable("ANDROID_KEY_PASSWORD").orNull,
    )
val configuredSigningValues = releaseSigningEnvironment.filterValues { !it.isNullOrBlank() }

require(configuredSigningValues.isEmpty() || configuredSigningValues.size == releaseSigningEnvironment.size) {
    "Release signing is partially configured; provide every ANDROID_KEYSTORE_* and ANDROID_KEY_* value."
}

// Minification is off for release builds. R8 leaves every org.webrtc class present
// and correctly named, yet the minified APK aborts inside WebRTC's JNI_OnLoad with
// "JNI DETECTED ERROR IN APPLICATION: java_class == null" the moment
// PeerConnectionFactory.initialize loads libjingle_peerconnection_so. The same
// source runs correctly unminified, so voice is unusable in a minified build.
// Re-enable with -Peva.minifyRelease=true only alongside a device voice test.
val minifyRelease = (providers.gradleProperty("eva.minifyRelease").orNull ?: "false").toBoolean()

android {
    namespace = "com.colonelpanic.eva"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "com.colonelpanic.eva"
        minSdk = 24
        targetSdk = 37
        versionCode = providers.environmentVariable("EVA_VERSION_CODE").orNull?.toInt() ?: 1
        versionName = providers.environmentVariable("EVA_VERSION_NAME").orNull ?: "0.1.0-dev"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    if (configuredSigningValues.isNotEmpty()) {
        signingConfigs.create("release") {
            storeFile = file(checkNotNull(releaseSigningEnvironment["ANDROID_KEYSTORE_FILE"]))
            storePassword = releaseSigningEnvironment["ANDROID_KEYSTORE_PASSWORD"]
            keyAlias = releaseSigningEnvironment["ANDROID_KEY_ALIAS"]
            keyPassword = releaseSigningEnvironment["ANDROID_KEY_PASSWORD"]
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = minifyRelease
            isShrinkResources = minifyRelease
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (configuredSigningValues.isNotEmpty()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    buildFeatures {
        aidl = true
        compose = true
        buildConfig = false
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = true
        checkDependencies = true
        warningsAsErrors = true
    }

    packaging {
        resources.excludes +=
            setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/DEPENDENCIES", "/about.html", "/OSGI-INF/l10n/plugin.properties")
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

ktlint {
    version.set("1.8.0")
    android.set(true)
}

dependencies {
    implementation(project(":eva-core"))
    implementation(libs.play.services.wearable)
    // Play services brings Fragment 1.0; keep its lifecycle bridge compatible with Activity Result.
    implementation(libs.androidx.fragment)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(project(":device-control-core"))
    implementation(project(":device-control-portal"))
    coreLibraryDesugaring(libs.desugar.jdk.libs.nio)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.media3.session)
    implementation(libs.kaml)
    implementation(libs.jgit)
    implementation(libs.jgit.ssh.apache) {
        // SFTP is unused, and its FileSystemProvider service builds an SSH client wherever java.nio.file loads providers.
        exclude(group = "org.apache.sshd", module = "sshd-sftp")
    }
    implementation(libs.slf4j.nop)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    implementation(libs.webrtc)
    implementation(libs.twilio.voice)

    debugImplementation(libs.androidx.compose.ui.tooling)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.junit)
    testImplementation(testFixtures(project(":eva-core")))
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.jgit.junit.ssh) {
        exclude(group = "org.apache.sshd", module = "sshd-sftp")
    }
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.uiautomator)
}
