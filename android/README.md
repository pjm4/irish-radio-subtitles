# Clois Feic Gaeilge — Android App

Native Kotlin + Jetpack Compose + Media3 ExoPlayer (`1.11.2`) client (`eu.cloisfeicgaeilge`, short name **Clois Feic Gaeilge**) for **RTÉ Raidió na Gaeltachta** with frame-exact synchronized Irish and English subtitles. Runs on Android 8.0+ (`minSdk 26`, `targetSdk 36`, `compileSdk 37.1`).

## Architecture (Zero Server Audio Bandwidth)

See the [end-to-end system architecture diagram](../README.md#architecture--security-model) in the main README for how the Android app, server, HLS publisher, and external APIs fit together.

- **Direct Audio Streaming (`memhls://`)**: Streams `https://www.rte.ie/manifests/rnag.m3u8` directly from RTÉ into an in-memory rolling HLS ring buffer (~184s total: 2-minute scrub-back behind the 38s live-edge offset + ~26s cushion, ~3.0 MB RAM) backed by a foreground `MediaSession` service (`RadioPlaybackService`, `mediaPlayback` foreground service type) for uninterrupted Android 14+ background playback, media notifications, and Bluetooth/lock-screen controls. Audio is never written to disk and is cleared immediately on Stop or exit.
- **Frame-Exact Subtitle Sync (`±23ms`)**: Indexes 64-bit FNV-1a ADTS 4-frame audio fingerprints across buffered segments and locks onto publisher fingerprints in `live_hls_subtitles.json` (falling back off-main-thread to 50 ms PCM envelope ZNCC matching via `AudioEnvelopeMatcher` across independent Triton encoder pools), staying synced across pre-roll ads, CDN edge switches, and pauses up to 2 minutes.
- **Pre-Roll Ad Expiration & Read-Only Lookup**: Parses Triton Digital ID3v2 metadata (`cue_id`/`ad_id`, `TLEN`, `PRIV` PTS) to expire pre-roll ads accurately even when upstream playlists leave stale `Advertisement` tags on live segments, and looks up server-cached Irish pre-roll ad subtitles read-only via `/api/ads/lookup` (zero audio is ever uploaded from the device).
- **Word Inspector**: Tap any Irish word to strip initial mutations (*Séimhiú*, *Urú*, `t-`, `n-`, `d'`), show a contextual English meaning via your backend (`/api/translate-word`), and open Teanglann.ie, Grammar, or Foclóir.ie.
- **English / Gaeilge UI**: Settings offers a persistent app language selector with full Irish localization (`values-ga`), including Word Inspector grammar labels, `/ga/` dictionary links, and media notifications. AAB language splits are disabled so Irish strings ship with every Play install.
- **Landscape Mode & Themes**: Full-viewport landscape playback with a collapsible side-by-side English translation and idiom panel, a compact transport bar, and a one-time rotation hint; **Light / Dark / System** themes follow the [DESIGN.md](../DESIGN.md) spec.
- **Live Status Banner & Quota Badge**: A status banner stays visible while the scale-to-zero backend wakes or playback resumes until live subtitles return, and the Settings badge appears only for ABAIR daily quota alerts (`/api/abair/status`).

## Configuration (`local.properties` -> `BuildConfig`)

All backend URLs and optional self-hosted credentials are read at build time from Gradle properties (`-P...`), environment variables, or `android/local.properties` (gitignored, precedence `-P` > env > `local.properties`) — never hardcoded in source control.

Copy the keys you need from [`local.properties.example`](local.properties.example) into `android/local.properties`:

```properties
sdk.dir=/path/to/Android/Sdk
CLOIS_SUBTITLES_URL=http://10.0.2.2:3456/data/live_hls_subtitles.json
# Optional (when subtitles are served from a separate CDN/R2 domain):
# CLOIS_API_BASE_URL=https://api.yourdomain.com
# Optional (R2 + custom presence worker only):
# CLOIS_PRESENCE_URL=https://presence.yourdomain.com/ping
# Optional (personal/self-hosted builds only — leave blank for public APKs):
# CLOIS_APP_SECRET=
```

If omitted, `CLOIS_SUBTITLES_URL` defaults to `http://10.0.2.2:3456/data/live_hls_subtitles.json` in `debug` builds and `""` in `release` builds. Release builds drop any non-`https://` URLs, and signed release builds (or `-PCLOIS_REQUIRE_RELEASE_URL=true`) fail fast unless `CLOIS_SUBTITLES_URL` is a valid `https://` URL. `CLOIS_STREAM_URL` defaults to `https://www.rte.ie/manifests/rnag.m3u8`.

Release versioning and Play upload-key signing use the same lookup: `CLOIS_VERSION_CODE` / `CLOIS_VERSION_NAME` (defaults match the current release) and `CLOIS_RELEASE_STORE_FILE`, `CLOIS_RELEASE_STORE_PASSWORD`, `CLOIS_RELEASE_KEY_ALIAS`, `CLOIS_RELEASE_KEY_PASSWORD` (keep the keystore outside the repo). Debug builds stamp `APP_BUILD` as `<UTC timestamp>-<short-sha>`; release builds use `<versionCode> (<versionName>) · <short-sha>` to match Play Console labels (override with `CLOIS_BUILD_ID`).

## Building & Running

1. Start the backend server and HLS publisher from the repository root:
   ```bash
   node --env-file=.env server.mjs
   node --env-file=.env publisher/hls-publisher.mjs
   ```
2. Open `android/` in **Android Studio** (Android SDK 37.1, JDK 17 or JDK 21) and click **Run**, or build from the command line using the included Gradle wrapper:
   ```bash
   cd android
   ./gradlew :app:assembleDebug
   ```
   For Google Play release bundles (an `https://` subtitles URL is required when signing):
   ```bash
   cd android
   ./gradlew :app:bundleRelease -PCLOIS_SUBTITLES_URL=https://<your-app-name>.fly.dev/data/live_hls_subtitles.json
   ```
   To inspect Play Console tracks or upload/promote signed `.aab` bundles via the Google Play Developer API v3 (zero dependencies; set `CLOIS_PLAY_SERVICE_ACCOUNT_KEY` in env or `android/local.properties`, keeping the JSON key outside the repo):
   ```bash
   node scripts/play-release.mjs status
   node scripts/play-release.mjs upload --track alpha --notes "Bug fixes and improvements."
   node scripts/play-release.mjs promote --from internal --to alpha
   ```
   Run unit tests and lint (as CI does) with:
   ```bash
   ./gradlew :app:testDebugUnitTest :app:lintDebug
   ```
3. Connecting a physical device during local development:
   - **USB cable (recommended)**: Run `adb reverse tcp:3456 tcp:3456` and set `CLOIS_SUBTITLES_URL=http://127.0.0.1:3456/data/live_hls_subtitles.json` in `android/local.properties`.
   - **Same Wi-Fi LAN**: Set `CLOIS_SUBTITLES_URL=http://<your-pc-lan-ip>:3456/data/live_hls_subtitles.json` (cleartext HTTP on LAN is enabled in `debug` builds only).

## Release Security & Third-Party Dependencies

- **Strict HTTPS-only in release**: `src/main/res/xml/network_security_config.xml` enforces `cleartextTrafficPermitted="false"` with zero cleartext exceptions. Emulator, `adb reverse`, and LAN HTTP testing are scoped strictly to `src/debug/res/xml/network_security_config.xml`.
- **Backup scoped to UI preferences only**: `android:allowBackup="true"` with `data_extraction_rules.xml` (Android 12+) and `backup_rules.xml` (Android 8–11) including only `clois_feic_gaeilge_prefs.xml` in cloud backup and device-to-device transfer, so display preferences survive reinstalls while no audio, caches, or other app data are backed up.
- **Minimal permissions**: Only `INTERNET`, `ACCESS_NETWORK_STATE`, `FOREGROUND_SERVICE`, and `FOREGROUND_SERVICE_MEDIA_PLAYBACK` (no `POST_NOTIFICATIONS` prompt).
- **Release secret stripping + R8 shrinking**: `ABAIR_KEY` and `GEMINI_API_KEY` remain strictly on the Node.js backend. Release builds enable `isMinifyEnabled = true` and `isShrinkResources = true`, strip `Log.v/d/i` calls, and automatically strip `CLOIS_APP_SECRET` to `""` unless `CLOIS_ALLOW_RELEASE_SECRETS=true` is explicitly set for a private self-hosted build.
- **Bundled fonts**: Newsreader, Red Hat Display, and Reddit Mono are licensed under SIL OFL 1.1 and viewable in-app under **Settings > Open Source Licenses**. **Settings > Privacy Policy** opens <https://cloisfeicgaeilge.eu/privacy> in the browser.
