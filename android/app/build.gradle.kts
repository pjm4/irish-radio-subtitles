import java.io.FileInputStream
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.isFile) {
        FileInputStream(file).use { load(it) }
    }
}

fun localConfig(key: String, default: String = ""): String {
    val raw = localProperties.getProperty(key)
        ?: providers.gradleProperty(key).orNull
        ?: System.getenv(key)
        ?: default
    return raw.trim()
}

fun buildConfigString(value: String): String {
    val escaped = value
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\r", "")
        .replace("\n", "")
    return "\"$escaped\""
}

val appBuildTimestamp: String = DateTimeFormatter.ofPattern("yyyyMMdd.HHmm'Z'")
    .withZone(ZoneOffset.UTC)
    .format(Instant.now())

val appBuildId: String = run {
    val repoRoot = rootProject.projectDir.parentFile ?: rootProject.projectDir
    val gitSha = runCatching {
        val proc = ProcessBuilder("git", "rev-parse", "--short", "HEAD")
            .directory(repoRoot)
            .redirectErrorStream(true)
            .start()
        val out = proc.inputStream.bufferedReader().readText().trim()
        if (proc.waitFor() == 0 && Regex("^[0-9a-fA-F]{4,16}$").matches(out)) out else ""
    }.getOrDefault("")
    val isDirty = if (gitSha.isNotEmpty()) {
        runCatching {
            val proc = ProcessBuilder("git", "status", "--porcelain", "--", "android")
                .directory(repoRoot)
                .redirectErrorStream(true)
                .start()
            val out = proc.inputStream.bufferedReader().readText().trim()
            proc.waitFor() == 0 && out.isNotEmpty()
        }.getOrDefault(false)
    } else {
        false
    }
    if (gitSha.isNotEmpty()) "$appBuildTimestamp-$gitSha${if (isDirty) "*" else ""}" else appBuildTimestamp
}

val configuredSubtitlesUrl: String = localConfig("CLOIS_SUBTITLES_URL", "")
val configuredVersionCode: Int = localConfig("CLOIS_VERSION_CODE", "1").toIntOrNull()?.coerceAtLeast(1) ?: 1
val configuredVersionName: String = localConfig("CLOIS_VERSION_NAME", "0.1.0").ifBlank { "0.1.0" }
val releaseStoreFilePath: String = localConfig("CLOIS_RELEASE_STORE_FILE", "")
val releaseStorePassword: String = localConfig("CLOIS_RELEASE_STORE_PASSWORD", "")
val releaseKeyAlias: String = localConfig("CLOIS_RELEASE_KEY_ALIAS", "")
val releaseKeyPassword: String = localConfig("CLOIS_RELEASE_KEY_PASSWORD", "")
val hasReleaseSigning: Boolean = releaseStoreFilePath.isNotBlank() &&
    file(releaseStoreFilePath).isFile &&
    releaseStorePassword.isNotBlank() &&
    releaseKeyAlias.isNotBlank() &&
    releaseKeyPassword.isNotBlank()

android {
    namespace = "com.cloisgaeilge.radio"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.cloisgaeilge.radio"
        minSdk = 26
        targetSdk = 35
        versionCode = configuredVersionCode
        versionName = configuredVersionName

        buildConfigField(
            "String",
            "APP_BUILD",
            buildConfigString(appBuildId)
        )
        buildConfigField(
            "String",
            "DEFAULT_PRESENCE_URL",
            buildConfigString(localConfig("CLOIS_PRESENCE_URL", ""))
        )
        buildConfigField(
            "String",
            "RNAG_HLS_STREAM_URL",
            buildConfigString(
                localConfig(
                    "CLOIS_STREAM_URL",
                    "https://www.rte.ie/manifests/rnag.m3u8",
                )
            )
        )
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStoreFilePath)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            buildConfigField(
                "String",
                "DEFAULT_SUBTITLES_URL",
                buildConfigString(
                    configuredSubtitlesUrl.ifBlank {
                        "http://10.0.2.2:3456/data/live_hls_subtitles.json"
                    }
                )
            )
            buildConfigField(
                "String",
                "DEFAULT_APP_SECRET",
                buildConfigString(localConfig("CLOIS_APP_SECRET", ""))
            )
        }
        release {
            // Release builds enforce strict HTTPS (network_security_config.xml); never default to
            // cleartext 10.0.2.2. Set an https:// CLOIS_SUBTITLES_URL at build time for releases.
            val releaseSubtitlesUrl = when {
                configuredSubtitlesUrl.startsWith("https://", ignoreCase = true) -> configuredSubtitlesUrl
                configuredSubtitlesUrl.isBlank() -> ""
                else -> ""
            }
            val allowReleaseSecrets =
                localConfig("CLOIS_ALLOW_RELEASE_SECRETS", "false").equals("true", ignoreCase = true)
            buildConfigField(
                "String",
                "DEFAULT_SUBTITLES_URL",
                buildConfigString(releaseSubtitlesUrl)
            )
            buildConfigField(
                "String",
                "DEFAULT_APP_SECRET",
                buildConfigString(if (allowReleaseSecrets) localConfig("CLOIS_APP_SECRET", "") else "")
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            ndk {
                debugSymbolLevel = "SYMBOL_TABLE"
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.common)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
    debugImplementation(libs.androidx.ui.tooling)
}
