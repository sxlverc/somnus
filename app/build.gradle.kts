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
        versionCode = 1
        versionName = "0.1.0"
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources.excludes += setOf(
            "META-INF/LICENSE*",
            "META-INF/DEPENDENCIES",
            "kotlin/**",
        )
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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
}

kotlin {
    compilerOptions {
        // SimpleBasePlayer, MediaSessionService and most of the Media3
        // surface we rely on are still marked @UnstableApi. Opting in once
        // here beats annotating every class and every call site.
        freeCompilerArgs.add("-opt-in=androidx.media3.common.util.UnstableApi")
    }
}
