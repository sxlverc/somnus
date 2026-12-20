import java.util.Properties

/**
 * Release signing credentials, deliberately kept out of git.
 *
 * A signing key cannot be rotated for an app that is already installed: every
 * future update has to be signed by the same key, so a leak is permanent.
 * Without this file the project still builds and the release APK is simply
 * unsigned, which keeps the repository usable by anyone who clones it.
 */
val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        keystorePropertiesFile.inputStream().use { load(it) }
    }
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
    // NOTE: org.jetbrains.kotlin.android is deliberately NOT applied.
    // AGP 9 has built-in Kotlin support and warns if the old plugin is present.
}

android {
    namespace = "dev.somnus.app"

    // Compose 1.13 requires compiling against API 37.1 or later. In AGP 9 the
    // minor API level is a separate property; `compileSdk = 37` alone resolves
    // to android-37.0 and fails the Compose dependency check.
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        applicationId = "dev.somnus.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 7
        versionName = "0.7.0"
    }

    buildFeatures {
        compose = true
        // The updater compares the running version against the latest
        // release, which means it has to know its own version.
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        // The module opts in to Media3's unstable API once, through the
        // Kotlin compiler flag at the bottom of this file. Lint does not read
        // Kotlin compiler arguments, so it reports every such call as
        // un-opted-in: 92 false positives, enough to bury a real finding.
        // Disabled here rather than annotating a hundred call sites, so the
        // opt-in decision stays recorded in exactly one place.
        disable += "UnsafeOptInUsageError"
        // A warning should not be able to break the build, but it should be
        // visible in the CI log.
        warningsAsErrors = false
        abortOnError = true
    }

    testOptions {
        unitTests {
            // Sound and SleepTimer touch android.os/annotation types that are
            // only stubs on the JVM. The logic under test never reads them,
            // so returning defaults keeps these as fast pure-JVM tests
            // instead of forcing an instrumented run on a device.
            isReturnDefaultValues = true
        }
    }

    packaging {
        resources.excludes += setOf(
            "META-INF/LICENSE*",
            "META-INF/DEPENDENCIES",
            "kotlin/**",
        )
    }

    signingConfigs {
        if (keystorePropertiesFile.exists()) {
            create("release") {
                storeFile = file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.media3.common)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
}

kotlin {
    compilerOptions {
        // SimpleBasePlayer, MediaSessionService and most of the Media3
        // surface we rely on are still marked @UnstableApi. Opting in once
        // here beats annotating every class and every call site.
        freeCompilerArgs.add("-opt-in=androidx.media3.common.util.UnstableApi")
    }
}
