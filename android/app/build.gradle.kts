import java.io.FileInputStream
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.isFile) {
        FileInputStream(file).use { load(it) }
    }
}

fun localConfig(key: String, default: String = ""): String {
    // Give explicit CLI -P Gradle properties and CI/env vars precedence over local.properties
    // so release builds on a dev machine cannot be silently overridden by local dev settings.
    val raw = providers.gradleProperty(key).orNull
        ?: System.getenv(key)
        ?: localProperties.getProperty(key)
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

fun requireHttpsOrBlank(raw: String): String =
    if (raw.startsWith("https://", ignoreCase = true)) raw else ""

val configuredSubtitlesUrl: String = localConfig("CLOIS_SUBTITLES_URL", "")
val configuredPresenceUrl: String = localConfig("CLOIS_PRESENCE_URL", "")
val configuredApiBaseUrl: String = localConfig("CLOIS_API_BASE_URL", "")
val configuredStreamUrl: String = localConfig(
    "CLOIS_STREAM_URL",
    "https://www.rte.ie/manifests/rnag.m3u8",
)
val configuredVersionCode: Int = localConfig("CLOIS_VERSION_CODE", "5").toIntOrNull()?.coerceAtLeast(1) ?: 5
val configuredVersionName: String = localConfig("CLOIS_VERSION_NAME", "0.1.4").ifBlank { "0.1.4" }
val configuredBuildId: String = localConfig("CLOIS_BUILD_ID", "")
val releaseStoreFilePath: String = localConfig("CLOIS_RELEASE_STORE_FILE", "")
val releaseStorePassword: String = localConfig("CLOIS_RELEASE_STORE_PASSWORD", "")
val releaseKeyAlias: String = localConfig("CLOIS_RELEASE_KEY_ALIAS", "")
val releaseKeyPassword: String = localConfig("CLOIS_RELEASE_KEY_PASSWORD", "")
val hasReleaseSigning: Boolean = releaseStoreFilePath.isNotBlank() &&
    file(releaseStoreFilePath).isFile &&
    releaseStorePassword.isNotBlank() &&
    releaseKeyAlias.isNotBlank() &&
    releaseKeyPassword.isNotBlank()

// Debug builds include timestamp + short git SHA for on-device diagnostics;
// release builds use a deterministic Play version + short git SHA for reproducible output.
val buildGitSha: String = run {
    val repoRoot = rootProject.projectDir.parentFile ?: rootProject.projectDir
    runCatching {
        val proc = ProcessBuilder("git", "rev-parse", "--short", "HEAD")
            .directory(repoRoot)
            .redirectErrorStream(true)
            .start()
        val out = proc.inputStream.bufferedReader().readText().trim()
        if (proc.waitFor() == 0 && Regex("^[0-9a-fA-F]{4,16}$").matches(out)) out else ""
    }.getOrDefault("")
}
val debugBuildId: String = run {
    val ts = DateTimeFormatter.ofPattern("yyyyMMdd.HHmm'Z'")
        .withZone(ZoneOffset.UTC)
        .format(Instant.now())
    if (buildGitSha.isNotEmpty()) "$ts-$buildGitSha" else ts
}
val releaseBuildId: String = configuredBuildId.ifBlank {
    val playVersion = "$configuredVersionCode ($configuredVersionName)"
    if (buildGitSha.isNotEmpty()) "$playVersion · $buildGitSha" else playVersion
}

android {
    namespace = "eu.cloisfeicgaeilge"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "eu.cloisfeicgaeilge"
        minSdk = 26
        targetSdk = 36
        versionCode = configuredVersionCode
        versionName = configuredVersionName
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
            buildConfigField("String", "APP_BUILD", buildConfigString(debugBuildId))
            buildConfigField(
                "String",
                "DEFAULT_SUBTITLES_URL",
                buildConfigString(
                    configuredSubtitlesUrl.ifBlank {
                        "http://10.0.2.2:3456/data/live_hls_subtitles.json"
                    }
                )
            )
            buildConfigField("String", "DEFAULT_PRESENCE_URL", buildConfigString(configuredPresenceUrl))
            buildConfigField("String", "DEFAULT_API_BASE_URL", buildConfigString(configuredApiBaseUrl))
            buildConfigField("String", "RNAG_HLS_STREAM_URL", buildConfigString(configuredStreamUrl))
            buildConfigField(
                "String",
                "DEFAULT_APP_SECRET",
                buildConfigString(localConfig("CLOIS_APP_SECRET", ""))
            )
        }
        release {
            // Release builds enforce strict HTTPS (network_security_config.xml); never embed
            // cleartext endpoints in release BuildConfig.
            val releaseSubtitlesUrl = requireHttpsOrBlank(configuredSubtitlesUrl)
            val releasePresenceUrl = requireHttpsOrBlank(configuredPresenceUrl)
            val releaseApiBaseUrl = requireHttpsOrBlank(configuredApiBaseUrl).trimEnd('/')
            val releaseStreamUrl = requireHttpsOrBlank(configuredStreamUrl)
                .ifBlank { "https://www.rte.ie/manifests/rnag.m3u8" }
            val requireReleaseUrl = hasReleaseSigning ||
                localConfig("CLOIS_REQUIRE_RELEASE_URL", "false").equals("true", ignoreCase = true)
            if (requireReleaseUrl && releaseSubtitlesUrl.isBlank()) {
                throw GradleException(
                    "Release signing/publishing requires an https:// CLOIS_SUBTITLES_URL " +
                        "(pass -PCLOIS_SUBTITLES_URL=https://... or set it in env / local.properties)."
                )
            }
            val allowReleaseSecrets =
                localConfig("CLOIS_ALLOW_RELEASE_SECRETS", "false").equals("true", ignoreCase = true)
            buildConfigField("String", "APP_BUILD", buildConfigString(releaseBuildId))
            buildConfigField("String", "DEFAULT_SUBTITLES_URL", buildConfigString(releaseSubtitlesUrl))
            buildConfigField("String", "DEFAULT_PRESENCE_URL", buildConfigString(releasePresenceUrl))
            buildConfigField("String", "DEFAULT_API_BASE_URL", buildConfigString(releaseApiBaseUrl))
            buildConfigField("String", "RNAG_HLS_STREAM_URL", buildConfigString(releaseStreamUrl))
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

    buildFeatures {
        compose = true
        buildConfig = true
    }

    bundle {
        language {
            // Keep both English and Irish (values-ga) strings in every Play Store AAB install
            // so users can switch the in-app language regardless of device system locale.
            enableSplit = false
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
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
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.common)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
    debugImplementation(libs.androidx.ui.tooling)
}
