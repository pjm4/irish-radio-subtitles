# Clois Feic Gaeilge — Android App

Native Kotlin + Jetpack Compose + Media3 ExoPlayer (`1.11.2`) client for **RTÉ Raidió na Gaeltachta** with frame-exact synchronized Irish and English subtitles.

## Architecture (Zero Server Audio Bandwidth)

See the [end-to-end system architecture diagram](../README.md#architecture--security-model) in the main README for how the Android app, server, HLS publisher, and external APIs fit together.

- **Direct Audio Streaming (`memhls://`)**: Streams `https://www.rte.ie/manifests/rnag.m3u8` directly from RTÉ into an in-memory rolling HLS ring buffer (~184s total: 2-minute scrub-back behind the 38s live-edge offset + ~26s cushion, ~3.0 MB RAM) backed by a foreground `MediaSession` service (`RadioPlaybackService`) for uninterrupted Android 14/15 background playback, media notifications, and Bluetooth/lock-screen controls. Audio is never written to disk and is cleared immediately on Stop or exit.
- **Frame-Exact Subtitle Sync (`±23ms`)**: Indexes 64-bit FNV-1a ADTS 4-frame audio fingerprints across buffered segments and locks onto publisher fingerprints in `live_hls_subtitles.json` (falling back off-main-thread to 50 ms PCM envelope ZNCC matching via `AudioEnvelopeMatcher` across independent Triton encoder pools), staying synced across pre-roll ads, CDN edge switches, and pauses up to 2 minutes.
- **Pre-Roll Ad Expiration & Read-Only Lookup**: Parses Triton Digital ID3v2 metadata (`cue_id`/`ad_id`, `TLEN`, `PRIV` PTS) to expire pre-roll ads accurately even when upstream playlists leave stale `Advertisement` tags on live segments, and looks up server-cached Irish pre-roll ad subtitles read-only via `/api/ads/lookup` (zero audio is ever uploaded from the device).
- **Word Inspector**: Tap any Irish word to strip initial mutations (*Séimhiú*, *Urú*, `t-`, `n-`, `d'`), show a contextual English meaning via your backend, and open Teanglann.ie, Grammar, or Foclóir.ie.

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

If omitted, `CLOIS_SUBTITLES_URL` defaults to `http://10.0.2.2:3456/data/live_hls_subtitles.json` in `debug` builds and `""` in `release` builds. Signed release builds (or `-PCLOIS_REQUIRE_RELEASE_URL=true`) fail fast unless `CLOIS_SUBTITLES_URL` is a valid `https://` URL. `CLOIS_STREAM_URL` defaults to `https://www.rte.ie/manifests/rnag.m3u8`.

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
   For Google Play release bundles:
   ```bash
   cd android
   ./gradlew :app:bundleRelease
   ```
3. Connecting a physical device during local development:
   - **USB cable (recommended)**: Run `adb reverse tcp:3456 tcp:3456` and set `CLOIS_SUBTITLES_URL=http://127.0.0.1:3456/data/live_hls_subtitles.json` in `android/local.properties`.
   - **Same Wi-Fi LAN**: Set `CLOIS_SUBTITLES_URL=http://<your-pc-lan-ip>:3456/data/live_hls_subtitles.json` (cleartext HTTP on LAN is enabled in `debug` builds only).

## Release Security & Third-Party Dependencies

- **Strict HTTPS-only in release**: `src/main/res/xml/network_security_config.xml` enforces `cleartextTrafficPermitted="false"` with zero cleartext exceptions. Emulator, `adb reverse`, and LAN HTTP testing are scoped strictly to `src/debug/res/xml/network_security_config.xml`.
- **Cloud backup & D2D transfer disabled**: `android:allowBackup="false"`, `data_extraction_rules.xml`, and `backup_rules.xml` exclude all app files and `SharedPreferences` from both cloud backup and Android 12+ device-to-device transfer.
- **Release secret stripping + R8 shrinking**: `ABAIR_KEY` and `GEMINI_API_KEY` remain strictly on the Node.js backend. Release builds enable `isMinifyEnabled = true` and `isShrinkResources = true`, strip `Log.v/d/i` calls, and automatically strip `CLOIS_APP_SECRET` to `""` unless `CLOIS_ALLOW_RELEASE_SECRETS=true` is explicitly set for a private self-hosted build.
- **Bundled fonts**: Newsreader, Red Hat Display, and Reddit Mono are licensed under SIL OFL 1.1 and viewable in-app under **Settings > About, Licenses & Privacy**.
