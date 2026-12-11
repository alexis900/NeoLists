import java.util.concurrent.TimeUnit

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

/**
 * Commit shown in the About card. Priority: GIT_COMMIT env, -PgitCommit,
 * then the local git checkout. Falls back to "unknown" outside a repository.
 */
fun resolveGitCommit(): String {
    listOf(
        providers.environmentVariable("GIT_COMMIT").orNull,
        providers.gradleProperty("gitCommit").orNull
    ).firstOrNull { !it.isNullOrBlank() }?.let { return it.trim().take(12) }

    return runCatching {
        val process = ProcessBuilder("git", "rev-parse", "--short=12", "HEAD")
            .directory(rootProject.projectDir)
            .redirectErrorStream(true)
            .start()
        val finished = process.waitFor(5, TimeUnit.SECONDS)
        val output = process.inputStream.bufferedReader().readText().trim()
        if (!finished) process.destroy()
        if (finished && process.exitValue() == 0) {
            output.takeIf { it.isNotBlank() } ?: "unknown"
        } else {
            "unknown"
        }
    }.getOrDefault("unknown")
}

val releaseKeystore = providers.environmentVariable("NEOLIST_KEYSTORE").orNull
val releaseStorePassword = providers.environmentVariable("NEOLIST_KEYSTORE_PASSWORD").orNull
val releaseKeyAlias = providers.environmentVariable("NEOLIST_KEY_ALIAS").orNull ?: "neolist"
val releaseKeyPassword = providers.environmentVariable("NEOLIST_KEY_PASSWORD").orNull
    ?: releaseStorePassword

android {
    namespace = "io.alexis900.neolists"
    compileSdk = 37

    defaultConfig {
        applicationId = "io.alexis900.neolists"
        minSdk = 26
        targetSdk = 37
        versionCode = 45
        versionName = "0.23.0"
        buildConfigField("String", "GIT_COMMIT", "\"${resolveGitCommit()}\"")
    }

    signingConfigs {
        if (!releaseKeystore.isNullOrBlank() && !releaseStorePassword.isNullOrBlank()) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.findByName("release")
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
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:domain"))
    implementation(project(":core:data"))
    implementation(project(":core:sync"))
    implementation(project(":core:network"))
    implementation(project(":core:auth"))
    implementation(project(":core:designsystem"))

    implementation(project(":feature:auth"))
    implementation(project(":feature:workspaces"))
    implementation(project(":feature:tasks"))
    implementation(project(":feature:habits"))
    implementation(project(":feature:lists"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material3)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)
    implementation(libs.androidx.work.runtime.ktx)
}
