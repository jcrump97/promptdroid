import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// Release signing comes from the environment (GitHub Actions secrets). Nothing secret lives in the repo.
val keystorePath: String? = System.getenv("TH_KEYSTORE_PATH")
// Preview builds (issue #102) are signed with a separate preview key, read only from PV_ variables, so a preview
// build never needs the release key and a release build never reads the preview one.
val previewKeystorePath: String? = System.getenv("PV_KEYSTORE_PATH")

android {
    namespace = "io.github.jcrump97.promptdroid"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.jcrump97.promptdroid"
        minSdk = 26
        targetSdk = 35
        // CI run numbers only go up, so every build installs over the previous one.
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        // CI sets it from the release tag (v1.2.0 -> 1.2.0), or dev.<run> for other builds.
        versionName = System.getenv("TH_VERSION_NAME")?.takeIf { it.isNotBlank() } ?: "1.0.0"
    }

    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("TH_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("TH_KEY_ALIAS")
                keyPassword = System.getenv("TH_KEY_PASSWORD")
            }
        }
        if (previewKeystorePath != null) {
            create("preview") {
                storeFile = file(previewKeystorePath)
                storePassword = System.getenv("PV_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("PV_KEY_ALIAS")
                keyPassword = System.getenv("PV_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // R8 is off in v1: the APK is sideloaded for one person, and an unshrunk build cannot
            // lose classes that kotlinx.serialization looks up by reflection.
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
        // A pull request's preview (issue #102): built like a release, but installed as a separate app
        // ("PromptDroid Preview", from src/preview/res), so it never touches the release app's snippets.
        create("preview") {
            initWith(getByName("release"))
            applicationIdSuffix = ".preview"
            signingConfig = signingConfigs.findByName("preview")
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

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":engine"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.kotlinx.coroutines.android)
}
