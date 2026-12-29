# Clois Gaeilge, Feic Gaeilge — Irish Radio Subtitles

[![CI](https://github.com/pjm4/irish-radio-subtitles/actions/workflows/ci.yml/badge.svg)](https://github.com/pjm4/irish-radio-subtitles/actions/workflows/ci.yml)
[![License: Apache-2.0](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)

Real-time Irish (`Gaeilge`) and English subtitles, phrase notes, and an interactive Word Inspector for **RTÉ Raidió na Gaeltachta** (24/7 live radio).

The core Node.js API server (`server.mjs`) and HLS subtitle publisher (`publisher/hls-publisher.mjs`) have **zero npm dependencies** — no `npm install` is required for local startup. An optional local YAMNet ONNX audio gate (`publisher/yamnet/`) + pure-Rust Symphonia AAC decoder is bundled in the Docker image to cut Gemini gate calls by ~90–95%.

Licensed under the [Apache License 2.0](LICENSE) (see [NOTICE](NOTICE) for third-party licenses, font attributions, and non-affiliation notices).

## Screenshots

<table>
  <tr>
    <th align="center" width="25%">Listen Live</th>
    <th align="center" width="25%">Live Subtitles &amp; Phrase Notes</th>
    <th align="center" width="25%">Multi-Speaker Dialogue</th>
    <th align="center" width="25%">Word Inspector</th>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/idle-light.png" width="195" alt="Clois Feic Gaeilge welcome screen with Listen Live button for RTÉ Raidió na Gaeltachta" /></td>
    <td align="center"><img src="docs/screenshots/live-light.png" width="195" alt="Clois Feic Gaeilge live Irish and English subtitles with active word highlighting and phrase notes" /></td>
    <td align="center"><img src="docs/screenshots/dialogue-light.png" width="195" alt="Clois Feic Gaeilge multi-speaker dialogue turns with speaker rails and active word highlighting" /></td>
    <td align="center"><img src="docs/screenshots/word-inspector-light.png" width="195" alt="Clois Feic Gaeilge Word Inspector showing base headword, contextual meaning, and dictionary links" /></td>
  </tr>
  <tr>
    <th align="center" width="25%">Learning Settings</th>
    <th align="center" width="25%">Gaeltacht Night (Dark)</th>
    <th align="center" width="25%">Music Pause (Ceol / Music)</th>
    <th align="center" width="25%">Live Subtitles (Dark)</th>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/settings-light.png" width="195" alt="Clois Feic Gaeilge settings for Show, Blur, or Hide English subtitles, English or Gaeilge app language, Light, Dark, or System theme, and display toggles" /></td>
    <td align="center"><img src="docs/screenshots/listening-dark.png" width="195" alt="Clois Feic Gaeilge Gaeltacht Night dark mode listening live to RTÉ Raidió na Gaeltachta" /></td>
    <td align="center"><img src="docs/screenshots/music-dark.png" width="195" alt="Clois Feic Gaeilge dark mode Ceol / Music pause card with harp artwork and live soundwave" /></td>
    <td align="center"><img src="docs/screenshots/live-dark.png" width="195" alt="Clois Feic Gaeilge dark mode live multi-speaker Irish and English subtitles with active word highlighting" /></td>
  </tr>
</table>

> **Non-Affiliation Notice:** Screenshots show the Android client displaying live subtitles from **RTÉ Raidió na Gaeltachta** powered by **ABAIR** speech recognition. *Clois Gaeilge, Feic Gaeilge* is an independent open-source project and is **not affiliated with, endorsed by, or sponsored by RTÉ / RTÉ Raidió na Gaeltachta (RnaG), ABAIR / Trinity College Dublin (TCD), Foras na Gaeilge (Teanglann.ie / Foclóir.ie), or Google**. Broadcast names and third-party trademarks shown in screenshots belong to their respective owners.

## Features

- **Native Android 24/7 Live Radio**: Streams live RTÉ Raidió na Gaeltachta directly from RTÉ to the phone (0 server audio bandwidth, zero audio uploads or proxying).
- **Zero-Token Cost Controls**:
  - Local YAMNet ONNX music gating (`YAMNET_MODE=hybrid`) and a Gemini Music Gate skip dead air, music, and spoken English before calling ABAIR (**0 ABAIR tokens**).
  - Server-side pre-roll ad subtitle caching (`ad-cache.mjs`) lets the publisher (or the optional Raspberry Pi seeder, `publisher/pi-ad-seeder.py`) cache repeated Irish RTÉ pre-roll ads once and serve them read-only to Android clients by ADTS fingerprint or `(adId, tlenMs)` with zero phone audio uploads.
  - Listener presence gating pauses live transcription automatically when no client is actively listening, and persistent daily ceilings (`GEMINI_DAILY_MAX_CALLS`, `GEMINI_DAILY_MAX_TOKENS`, `WORD_TRANSLATE_DAILY_MAX_CALLS`, `AD_SUBMIT_DAILY_MAX_CALLS`) cap maximum API spend.
- **Frame-Exact HLS Audio-Subtitle Sync (`±23ms`)**:
  - The Android app streams audio directly from RTÉ into a volatile RAM ring buffer (~184s total: 2-minute scrub-back behind the 38s live edge + ~26s cushion, ~3.0 MB RAM, never written to disk) backed by a foreground `MediaSession` playback service with lock-screen and Bluetooth controls.
  - Both the HLS publisher and Android client expire Triton Digital pre-roll ads using ID3v2 metadata (`cue_id`/`ad_id`, `TLEN`, `PRIV` PTS) and lock independent HLS sessions within `±23ms` using 64-bit FNV-1a ADTS 4-frame audio fingerprints plus a cross-encoder 50 ms PCM envelope ZNCC fallback (`AudioEnvelopeMatcher`) across pre-roll ads, CDN edge switches, and pauses up to 2 minutes.
- **Irish Learning Tools**:
  - Intra-card word-level highlighting aligned via ABAIR `/v4/subtitles` timed utterances, 25 ms vocal-band energy envelopes, and Irish syllable weighting (`publisher/word-align.mjs`), plus multi-speaker dialogue turns.
  - Toggleable English subtitles (**Show** / **Blur** / **Hide**) and multi-word phrase notes.
  - **Word Inspector**: Tap any Irish word to strip initial mutations (*Séimhiú*, *Urú*, `t-`, `n-`, `d'`), see a contextual English meaning via `/api/translate-word`, and open Teanglann.ie, Grammar, or Foclóir.ie.
- **App Experience**:
  - Full **English / Gaeilge** app UI language selector in Settings (Irish strings always bundled in the AAB), including Word Inspector grammar labels, `/ga/` dictionary links, and media notifications.
  - Landscape subtitle mode with a collapsible side-by-side English translation and idiom panel, a compact transport bar, and a one-time rotation hint.
  - **Light / Dark / System** themes (*Aran Linen & Sea Glass* / *Gaeltacht Night*, see [DESIGN.md](DESIGN.md)) and a live status banner while the scale-to-zero backend wakes or playback resumes.

## Architecture & Security Model

```text
+------------------------------------+
|        Android App (Phone)         |
| - ExoPlayer + memhls:// RAM buffer |
| - ADTS + envelope sync (+/-23ms)   |
| - Read-only /api/ads/lookup        |
| - Word Inspector & dialogue cards  |
+-----+----------------------+-------+
      |                      | HTTPS (opt. X-App-Secret)
      |                      | (presence ping, subtitles,
      |                      |  ad lookup, word lookup)
      |                      v
      |       +--------------------------------------------------------------+
      |       |       Fly.io Container (single instance, scale-to-zero)      |
      |       |                                                              |
      |       |  +--------------------------------------------------------+  |
      |       |  |               Server (server.mjs :3456)                |  |
      |       |  | - Auth/rate-limit/budget gate + /healthz (auto-wake)   |  |
      |       |  | - Tracks active listener presence                      |  |
      |       |  | - Serves subtitle JSON, read-only ad cache, word API   |  |
      |       |  | - Persists caches & usage counters on /data volume     |  |
      |       |  +---------+--------------------+-------------------------+  |
      |       |            ^ reads JSON         ^ loopback presence &        |
      |       |            |                    | internal ad-cache submit   |
      |       |  [ live_hls_subtitles.json ]    | (sleeps at 0 tokens idle)  |
      |       |            ^                    |                            |
      |       |            | writes JSON        |                            |
      |       |  +---------+--------------------+-------------------------+  |
      |       |  |        Publisher (publisher/hls-publisher.mjs)         |  |
      |       |  | - Caches unseen pre-roll ads server-side               |  |
      |       |  | - Local YAMNet ONNX + Rust AAC decode (hybrid gate)    |  |
      |       |  | - Borderline Gemini gate, ABAIR ASR, word align & EN   |  |
      |       |  +---+--------------------+------------------+---------+--+  |
      +------|--------------------|------------------|---------|-------------+
      |      | HLS .aac           | gate / translate | ASR +   | (opt)
      |      |                    | (Server also     | quota   | JSON
      |      |                    |  calls for words)|         | copy
      v      v                    v                  v         v
+-------------------------+      +----------------+   +----------+ +--------+
|    RTÉ / Triton CDN     |      |   Gemini API   |   | ABAIR v4 | | R2 CDN |
| - Live RnaG HLS stream  |      | - Borderline   |   | - Irish  | | (opt.) |
| - Pre-roll ad segments  |      |   music gate   |   |   ASR    | +--------+
+-------------------------+      | - EN translate |   | - Daily  |
                                 | - Word lookup  |   |   quota  |
                                 +----------------+   +----------+
```

**Live flow**:
1. The Android app streams live audio directly from RTÉ/Triton into its volatile RAM buffer (0 server audio bandwidth, zero audio uploads) and sends ephemeral presence pings to `server.mjs`, waking the Fly.io container if stopped.
2. `publisher/hls-publisher.mjs` sees an active listener via loopback `/api/hls/presence/status`, fetches the same RTÉ HLS segments, caches unseen Irish pre-roll ads server-side via loopback `/api/ads/submit`, filters clear music/silence locally via YAMNet ONNX (`clois-aac-dec` + `yamnet.onnx`), sends borderline segments to Gemini, transcribes spoken Irish with ABAIR v4, aligns word timings and speaker turns, translates to English with Gemini, and writes UTC-stamped subtitles plus 64-bit ADTS audio fingerprints (and 50 ms PCM envelopes) to `public/data/live_hls_subtitles.json` (and optionally Cloudflare R2).
3. The Android app polls `live_hls_subtitles.json` over HTTPS and matches ADTS fingerprints (or PCM envelopes across Triton encoder pools) against its RAM buffer to lock subtitles within `±23ms`.
4. When no listener is active, the publisher idles at 0 API tokens and Fly.io automatically stops the container.

- **Backend-only API keys**: `ABAIR_KEY` and `GEMINI_API_KEY` live strictly on the server (`.env` or cloud secrets) and are never shipped in the Android APK.
- **Public vs. private hosting**:
  - **Public Android backend** (e.g., for a Google Play release): Run without `APP_SECRET`, keeping `ALLOW_PUBLIC_TRANSCRIBE=false`, `/api/ads/submit` restricted to the co-located publisher (loopback + per-boot `INTERNAL_PUBLISHER_TOKEN`) or `X-Admin-Key` (`ADMIN_KEY`) callers, per-IP rate limits, global concurrency caps, and hard daily Gemini ceilings active.
  - **Private/self-hosted backend**: Set `APP_SECRET` (and matching `CLOIS_APP_SECRET` in private builds) to require `X-App-Secret` on all endpoints except `/healthz`.
- **Hardened Android releases**: Release builds enforce strict HTTPS with zero cleartext exceptions (`src/main/res/xml/network_security_config.xml`), allow local/LAN HTTP only in debug builds, fail fast when signed without an `https://` `CLOIS_SUBTITLES_URL`, scope Android backup and device-to-device transfer strictly to local UI preferences (`backup_rules.xml` / `data_extraction_rules.xml`), enable R8 code + resource shrinking, automatically strip `CLOIS_APP_SECRET` from release `BuildConfig`, and keep audio strictly in volatile RAM.

## Project Structure

| Path | Description |
| --- | --- |
| `android/` | Native Kotlin + Jetpack Compose + Media3 ExoPlayer (`1.11.2`) client (`eu.cloisfeicgaeilge`) with volatile 2-minute RAM HLS ring buffer, foreground `MediaSession` service, ADTS + envelope sync, landscape mode, and English / Irish UI. See [`android/README.md`](android/README.md). |
| `publisher/hls-publisher.mjs` | Zero-dependency RTÉ RnaG HLS subtitle publisher with presence gating, server-side pre-roll ad caching, ADTS + PCM envelope fingerprinting, local JSON output, and optional Cloudflare R2 upload. |
| `publisher/word-align.mjs` | Intra-card Irish word timing and multi-speaker dialogue turn aligner combining ABAIR `/v4/subtitles` utterances, 25 ms vocal-band energy envelopes, and Irish syllable weights. |
| `publisher/yamnet/` | Optional local YAMNet ONNX audio gate (`onnxruntime-node`, SHA-256 verified `yamnet.onnx`) and pure-Rust Symphonia ADTS AAC decoder (`clois-aac-dec`). |
| `publisher/pi-ad-seeder.py` | Optional standalone Python 3.9+ (stdlib-only) pre-roll ad seeder for a Raspberry Pi on an Irish IP; captures complete RTÉ pre-roll ads and submits unseen ones via `X-Admin-Key` to `/api/ads/submit`. |
| `server.mjs` / `ad-cache.mjs` | Zero-dependency `node:http` API server for subtitle feed and presence hosting, pre-roll ad cache, word translation, ABAIR quota status, and daily Gemini budget enforcement. |
| `lib/` | Shared backend helpers (`atomic-fs.mjs` for crash-safe JSON writes, `build-info.mjs` for build/version stamps). |
| `cloudflare-worker/` | `site-worker.js` serves the landing page and canonical [Privacy Policy](https://cloisfeicgaeilge.eu/privacy) without waking Fly.io; optional `presence-worker.js` + `wrangler.toml.example` provide remote listener heartbeats so a self-hosted publisher sleeps at 0 API tokens when idle. |
| `Dockerfile` / `fly.toml` / `docker-entrypoint.sh` | Single-container Fly.io deployment (`node:26-bookworm-slim`, London `lhr`, 256 MB RAM, persistent `/data` volume, auto-stop/start on HTTP); the entrypoint supervises `server.mjs` + publisher. |
| `tests/` | Zero-dependency `node --test` security and unit tests for the backend. |
| `.github/workflows/` | CI (Node checks + tests, Rust decoder, Docker smoke test, Android tests/lint/release builds, secret scanning) and tag-triggered GitHub Releases from [`CHANGELOG.md`](CHANGELOG.md). |
| `Caddyfile.example` | Example Caddy reverse-proxy config with automatic HTTPS and stripped spoofable IP headers for VPS self-hosting. |

## Prerequisites

- **Node.js 20.6+** (uses built-in `--env-file`, `fetch`, and `AbortSignal.any`; CI and the Docker image use Node.js 26)
- **Backend API Keys** (stored in `.env`, never committed):
  - `ABAIR_KEY` — Irish speech recognition key from [ABAIR (abair.ie)](https://abair.ie)
  - `GEMINI_API_KEY` — Google AI Studio key for music gating, English translation, phrase notes, and contextual word lookup
- **Android Build Toolchain** (for the Android app):
  - **Android Studio** (recommended) or **JDK 17 / JDK 21** + **Android SDK 37.1** + **Gradle 9.9.4** (wrapper included; AGP `9.5.3`, Kotlin `2.5.0`)
  - Runs on Android 8.0+ (`minSdk 26`, `targetSdk 36`)

## Quick Start

### 1. Configure Backend Environment

Copy `.env.example` to `.env` and add your keys:

```bash
cp .env.example .env
```

```env
ABAIR_KEY=your_abair_api_key
GEMINI_API_KEY=your_gemini_api_key
# Optional: protect private endpoints with a shared X-App-Secret header
# APP_SECRET=your_random_secret
# Optional: admin key for /api/ads/submit (also enables local publisher ad caching)
# ADMIN_KEY=your_admin_secret
```

Never commit `.env`. See [`.env.example`](.env.example) for every optional server, budget, cache, YAMNet, and R2 setting.

### 2. Start the Backend Server & HLS Publisher

Terminal 1 — presence API, quota status, word lookup, ad cache, and local subtitle feed (`http://localhost:3456`):

```bash
node --env-file=.env server.mjs
```

Terminal 2 — HLS subtitle publisher (idles at 0 API tokens until an Android client presses Play):

```bash
node --env-file=.env publisher/hls-publisher.mjs
```

To verify RTÉ HLS manifest parsing and ADTS fingerprinting with 0 API calls:

```bash
node publisher/hls-publisher.mjs --dry-run
```

### 3. Configure & Build the Android App

App endpoints and optional self-hosted secrets are injected at build time from Gradle `-P` properties, environment variables, or `android/local.properties` (gitignored) into `BuildConfig` (precedence: `-P` > env > `local.properties`). See [`android/local.properties.example`](android/local.properties.example) and [`android/README.md`](android/README.md).

1. Open `android/` in **Android Studio** (or create `android/local.properties` with `sdk.dir=...`).
2. Add your target subtitle feed URL to `android/local.properties`:

   ```properties
   # Android Emulator -> host machine port 3456 (default in debug if omitted)
   CLOIS_SUBTITLES_URL=http://10.0.2.2:3456/data/live_hls_subtitles.json

   # Physical phone over USB (`adb reverse tcp:3456 tcp:3456`)
   # CLOIS_SUBTITLES_URL=http://127.0.0.1:3456/data/live_hls_subtitles.json

   # Physical phone on same Wi-Fi LAN (debug builds only)
   # CLOIS_SUBTITLES_URL=http://<your-pc-lan-ip>:3456/data/live_hls_subtitles.json

   # Hosted Fly.io HTTPS server or Cloudflare R2
   # CLOIS_SUBTITLES_URL=https://<your-app-name>.fly.dev/data/live_hls_subtitles.json
   ```

3. For **personal/self-hosted builds only**, you may optionally set `CLOIS_APP_SECRET` (to match server `APP_SECRET`), `CLOIS_API_BASE_URL` (when serving subtitles from a CDN separate from your API server), or `CLOIS_PRESENCE_URL` (for R2 + Cloudflare Worker presence).
4. Build and run using Android Studio or the included Gradle wrapper (`./gradlew` / `gradlew.bat`, requires JDK 17 or JDK 21):

   ```bash
   cd android
   ./gradlew :app:assembleDebug
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```

   For Google Play release builds, build an Android App Bundle (`.aab`):

   ```bash
   cd android
   ./gradlew :app:bundleRelease -PCLOIS_SUBTITLES_URL=https://<your-app-name>.fly.dev/data/live_hls_subtitles.json
   ```

   Release versioning (`CLOIS_VERSION_CODE`, `CLOIS_VERSION_NAME`) and upload-key signing (`CLOIS_RELEASE_STORE_FILE`, `CLOIS_RELEASE_STORE_PASSWORD`, `CLOIS_RELEASE_KEY_ALIAS`, `CLOIS_RELEASE_KEY_PASSWORD`) use the same `-P` / env / `local.properties` lookup. Release builds stamp `APP_BUILD` as `<versionCode> (<versionName>) · <short-sha>` to match Play Console labels.

> **Public APK Security Note**: Any value compiled into `BuildConfig` can be extracted from a distributed APK. Release builds enforce HTTPS-only, fail fast when signed without an `https://` `CLOIS_SUBTITLES_URL`, and automatically strip `CLOIS_APP_SECRET` unless you explicitly opt in with `CLOIS_ALLOW_RELEASE_SECRETS=true` for a private self-hosted build.

## Self-Hosting & Cloud Deployment

- **Fly.io (Recommended — Low Latency `lhr`, Automatic HTTPS & Idle Auto-Stop)**:
  1. Install [`flyctl`](https://fly.io/docs/flyctl/install/) and sign in (`fly auth login`).
  2. Pick a unique app name in `fly.toml` (or run `fly apps create <your-app-name>` and update `app = "<your-app-name>"`).
  3. Create the 1 GB persistent `/data` volume for word/ad caches and daily Gemini budget tracking:
     ```bash
     fly volumes create clois_data --size 1 --region lhr
     ```
  4. Set backend secrets (never stored in the repo):
     ```bash
     # Public Android backend (no APP_SECRET; relies on ALLOW_PUBLIC_TRANSCRIBE=false, rate limits, and daily caps):
     fly secrets set ABAIR_KEY=your_abair_key GEMINI_API_KEY=your_gemini_key ADMIN_KEY=your_admin_secret

     # Private/personal backend (also require X-App-Secret on all routes):
     fly secrets set ABAIR_KEY=your_abair_key GEMINI_API_KEY=your_gemini_key ADMIN_KEY=your_admin_secret APP_SECRET=your_random_secret
     ```
  5. Deploy a **single machine** (`--ha=false` prevents running duplicate HLS publishers and doubling ABAIR token usage):
     ```bash
     fly deploy --ha=false --build-arg BUILD_SHA=$(git rev-parse --short HEAD)
     ```
  6. Point `CLOIS_SUBTITLES_URL` in `android/local.properties` (or `-PCLOIS_SUBTITLES_URL=...`) to `https://<your-app-name>.fly.dev/data/live_hls_subtitles.json`.
  7. Tail logs anytime with `fly logs`. If you ever see OOM restarts under heavy load, bump RAM in one command: `fly scale memory 512`.
- **Raspberry Pi / VPS -> Cloudflare R2**: See [`publisher/README.md`](publisher/README.md) to publish `subtitles.json` to an R2 bucket behind a custom HTTPS domain and pair it with [`cloudflare-worker/presence-worker.js`](cloudflare-worker/presence-worker.js).
- **Raspberry Pi Pre-Roll Ad Seeder (optional)**: Run [`publisher/pi-ad-seeder.py`](publisher/pi-ad-seeder.py) on an Irish IP to pre-populate the server ad cache with `ADMIN_KEY`; see [`publisher/README.md`](publisher/README.md#raspberry-pi-pre-roll-ad-seeder-optional).
- **Self-Hosted VPS / Reverse Proxy**: See [`Caddyfile.example`](Caddyfile.example) for automatic HTTPS with stripped proxy headers, and set `NODE_ENV=production`, `TRUST_PROXY=true`, and `ADMIN_KEY` in `.env`.

## Testing & Releases

- Backend: `node --test tests/*.test.mjs` (plus the `node --check` list in [CONTRIBUTING.md](CONTRIBUTING.md)).
- Android: `cd android && ./gradlew :app:testDebugUnitTest :app:lintDebug`.
- Releases: update [CHANGELOG.md](CHANGELOG.md) and push a `v*` tag; `.github/workflows/release.yml` publishes the matching GitHub Release.

## Attribution, Non-Affiliation & Broadcast Content Notice

Clois Gaeilge, Feic Gaeilge is an independent open-source project and is **not affiliated with, endorsed by, or sponsored by RTÉ, ABAIR / Trinity College Dublin, Foras na Gaeilge, or Google**.

- **RTÉ Raidió na Gaeltachta**: Live radio broadcasts belong to **Raidió Teilifís Éireann (RTÉ)**. Audio streams directly from RTÉ to the listener's Android device in volatile RAM and is never saved to disk, uploaded, proxied, or redistributed.
- **ABAIR (Trinity College Dublin)**: Irish automatic speech recognition is powered by [ABAIR](https://abair.ie), Phonetics and Speech Laboratory, Trinity College Dublin. Please review ABAIR's API terms of use and quota limits before running a public deployment.
- **Foras na Gaeilge**: Dictionary buttons deep-link to public pages on [Teanglann.ie](https://www.teanglann.ie) and [Foclóir.ie](https://www.focloir.ie) in the user's device browser.
- **Google**: Translation, phrase notes, contextual word definitions, and fallback music gating use the Google Gemini API.
- See the [Privacy Policy](https://cloisfeicgaeilge.eu/privacy) ([PRIVACY.md](PRIVACY.md)), [SECURITY.md](SECURITY.md), and [NOTICE](NOTICE) for privacy, security, and third-party license details.

## License

Copyright 2026 Clois Feic Gaeilge Contributors. Licensed under the [Apache License, Version 2.0](LICENSE) (code and original assets only; see [NOTICE](NOTICE)).
