import java.util.concurrent.TimeUnit

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

/**
 * Commit shown in the About card. Priority: -PgitCommit/GIT_COMMIT override,
 * local .git metadata (including worktrees), then the git CLI.
 * Falls back to "unknown" outside a repository.
 */
fun gitDirOf(dotGit: File): File {
    if (dotGit.isDirectory) return dotGit
    val path = dotGit.readText().lineSequence()
        .firstOrNull { it.startsWith("gitdir:") }
        ?.substringAfter("gitdir:")
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: return dotGit
    val target = File(path)
    return if (target.isAbsolute) target else File(dotGit.parentFile, path)
}

fun commitFromGitMetadata(): String? {
    var dir: File? = rootProject.projectDir
    var dotGit: File? = null
    while (dir != null && dotGit == null) {
        val candidate = File(dir, ".git")
        if (candidate.exists()) dotGit = candidate
        dir = dir.parentFile
    }
    if (dotGit == null) return null
    val gitDir = gitDirOf(dotGit)
    val commonDir = runCatching {
        val common = File(gitDir, "commondir")
        if (!common.isFile) {
            gitDir
        } else {
            val path = common.readText().trim()
            val target = File(path)
            if (target.isAbsolute) target else File(gitDir, path)
        }
    }.getOrDefault(gitDir)
    val head = runCatching { File(gitDir, "HEAD").readText().trim() }.getOrNull()
        ?: return null
    val rawHash = if (head.startsWith("ref:")) {
        val ref = head.substringAfter("ref:").trim()
        val loose = File(commonDir, ref)
        if (loose.isFile) {
            loose.readText().trim()
        } else {
            val packed = File(commonDir, "packed-refs")
            if (!packed.isFile) {
                null
            } else {
                packed.readLines()
                    .firstOrNull { line ->
                        !line.startsWith("#") &&
                            !line.startsWith("^") &&
                            line.substringAfter(' ', "").trim() == ref
                    }
                    ?.substringBefore(' ')
                    ?.trim()
            }
        }
    } else {
        head
    }
    return rawHash
        ?.takeIf { hash -> hash.length >= 7 && hash.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' } }
        ?.take(12)
}

fun resolveGitCommit(): String {
    listOf(
        providers.gradleProperty("gitCommit").orNull,
        providers.environmentVariable("GIT_COMMIT").orNull
    ).firstOrNull { !it.isNullOrBlank() }?.let { return it.trim().take(12) }

    commitFromGitMetadata()?.let { return it }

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
        versionCode = 80
        versionName = "0.46.0"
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
