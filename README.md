# Clois Gaeilge, Feic Gaeilge — Irish Radio Subtitles

Real-time Irish (`Gaeilge`) and English subtitles, phrase notes, and an interactive Word Inspector for **RTÉ Raidió na Gaeltachta** (24/7 live radio).

The core Node.js server (`server.mjs`) and HLS subtitle publisher (`publisher/hls-publisher.mjs`) have **zero npm dependencies** — no `npm install` or frontend build step is required for local startup. An optional local YAMNet ONNX audio gate (`publisher/yamnet/`) + pure-Rust Symphonia AAC decoder is bundled in the Docker image to cut Gemini gate calls by ~90–95%.

Licensed under the [Apache License 2.0](LICENSE) (see [NOTICE](NOTICE) for third-party licenses, font attributions, and non-affiliation notices).

## Features

- **Android-First 24/7 Live Radio**: Native Android Direct HLS app streams live RTÉ Raidió na Gaeltachta directly to the phone (0 server audio bandwidth). An optional local Web Live DVR player is included for local/development use and disabled by default in production (`ENABLE_LIVE_DVR=false`).
- **Zero-Token Cost Controls**:
  - Local silence detection, optional local YAMNet ONNX music gating (`YAMNET_MODE=hybrid`), and a Gemini Music Gate skip dead air, music, and spoken English before calling ABAIR (**0 ABAIR tokens**).
  - Server-side pre-roll ad subtitle caching (`ad-cache.mjs`) lets the publisher cache repeated Irish RTÉ pre-roll ads once and serve them read-only to Android clients by ADTS fingerprint or `(adId, tlenMs)` with zero phone audio uploads.
  - Listener presence gating pauses live transcription automatically when no client is actively listening, and persistent daily ceilings (`GEMINI_DAILY_MAX_CALLS`, `GEMINI_DAILY_MAX_TOKENS`, `WORD_TRANSLATE_DAILY_MAX_CALLS`, `AD_SUBMIT_DAILY_MAX_CALLS`) cap maximum API spend.
- **Frame-Exact HLS Audio-Subtitle Sync (`±23ms`)**:
  - The Android app streams audio directly from RTÉ into a volatile RAM ring buffer (~184s total: 2-minute scrub-back behind the 38s live edge + ~26s cushion, ~3.0 MB RAM, never written to disk) backed by a foreground `MediaSession` playback service with lock-screen and Bluetooth controls.
  - Both the HLS publisher and Android client expire Triton Digital pre-roll ads using ID3v2 metadata (`cue_id`/`ad_id`, `TLEN`, `PRIV` PTS) and lock independent HLS sessions within `±23ms` using 64-bit FNV-1a ADTS 4-frame audio fingerprints plus a cross-encoder 50 ms PCM envelope ZNCC fallback (`AudioEnvelopeMatcher`) across pre-roll ads, CDN edge switches, and pauses up to 2 minutes.
- **Irish Learning Tools**:
  - Proportional word-level highlighting synced to each segment's speech span.
  - Toggleable English subtitles (**Show** / **Blur** / **Hide** in Android), multi-word phrase notes, and a fullscreen **TV Strip** view in the local web client.
  - **Word Inspector**: Tap any Irish word to strip initial mutations (*Séimhiú*, *Urú*, `t-`, `n-`, `d'`), see a contextual English meaning (Android via `/api/translate-word`), and open Teanglann.ie, Grammar, or Foclóir.ie.

## Architecture & Security Model

```text
+------------------------------------+      +--------------------------------+
|        Android App (Phone)         |      |   Web Browser (Local / Dev)    |
| - ExoPlayer + memhls:// RAM buffer |      | - Optional Live DVR player     |
| - ADTS + envelope sync (+/-23ms)   |      |   (disabled in prod by default)|
| - Read-only /api/ads/lookup        |      | - Word Inspector & TV Strip    |
+-----+----------------------+-------+      +---------------+----------------+
      |                      | HTTPS (opt. X-App-Secret)    | HTTP/HTTPS
      |                      | (presence ping, subtitles,   | (local dev only)
      |                      |  ad lookup, word lookup)     |
      |                      v                              v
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
      |       |  | - Borderline Gemini gate, ABAIR ASR, EN translate      |  |
      |       |  +---+--------------------+------------------+---------+--+  |
      +------|--------------------|------------------|---------|-------------+
      |      | HLS .aac           | gate / translate | ASR +   | (opt)
      |      |                    | (Server also     | quota   | JSON
      |      |                    |  calls for words)|         | copy
      v      v                    v                  v         v
+-------------------------+      +----------------+   +----------+ +--------+
|    RTÉ / Triton CDN     |      |   Gemini API   |   | ABAIR v4 | | R2 CDN |
| - Live RnaG HLS & MP3   |      | - Borderline   |   | - Irish  | | (opt.) |
| - Pre-roll ad segments  |      |   music gate   |   |   ASR    | +--------+
+-------------------------+      | - EN translate |   | - Daily  |
                                 | - Word lookup  |   |   quota  |
                                 +----------------+   +----------+
```

**Live flow**:
1. The Android app streams live audio directly from RTÉ/Triton into its volatile RAM buffer (0 server audio bandwidth, zero audio uploads) and sends ephemeral presence pings to `server.mjs`, waking the Fly.io container if stopped.
2. `publisher/hls-publisher.mjs` sees an active listener via loopback `/api/hls/presence/status`, fetches the same RTÉ HLS segments, caches unseen Irish pre-roll ads server-side via loopback `/api/ads/submit`, filters clear music/silence locally via YAMNet ONNX (`clois-aac-dec` + `yamnet.onnx`), sends borderline segments to Gemini, transcribes spoken Irish with ABAIR v4, translates to English with Gemini, and writes UTC-stamped subtitles plus 64-bit ADTS audio fingerprints (and 50 ms PCM envelopes) to `public/data/live_hls_subtitles.json` (and optionally Cloudflare R2).
3. The Android app polls `live_hls_subtitles.json` over HTTPS and matches ADTS fingerprints (or PCM envelopes across Triton encoder pools) against its RAM buffer to lock subtitles within `±23ms`.
4. When no listener is active, the publisher idles at 0 API tokens and Fly.io automatically stops the container.

- **Backend-only API keys**: `ABAIR_KEY` and `GEMINI_API_KEY` live strictly on the server (`.env` or cloud secrets) and are never shipped to the browser or Android APK.
- **Public vs. private hosting**:
  - **Public Android backend** (e.g., for a Google Play release): Run without `APP_SECRET`, keeping `ENABLE_LIVE_DVR=false`, `ALLOW_PUBLIC_TRANSCRIBE=false`, loopback-only `/api/ads/submit`, per-IP rate limits, global concurrency caps, and hard daily Gemini ceilings active.
  - **Private/self-hosted backend**: Set `APP_SECRET` (and matching `CLOIS_APP_SECRET` in private builds) to require `X-App-Secret` on all endpoints except `/healthz`. Note that enabling `APP_SECRET` intentionally blocks direct browser access to the web UI because browsers do not send custom `X-App-Secret` headers on page loads.
- **Hardened Android releases**: Release builds enforce strict HTTPS with zero cleartext exceptions (`src/main/res/xml/network_security_config.xml`), allow local/LAN HTTP only in debug builds, fail fast when signed without an `https://` `CLOIS_SUBTITLES_URL`, block both cloud backup and Android 12+ device-to-device transfer (`allowBackup="false"`), enable R8 code + resource shrinking, automatically strip `CLOIS_APP_SECRET` from release `BuildConfig`, and keep audio strictly in volatile RAM.

## Project Structure

| Path | Description |
| --- | --- |
| `android/` | Native Kotlin + Jetpack Compose + Media3 ExoPlayer (`1.5.1`) client with volatile 2-minute RAM HLS ring buffer, foreground `MediaSession` service, and ADTS + envelope sync. |
| `publisher/hls-publisher.mjs` | Zero-dependency RTÉ RnaG HLS subtitle publisher with presence gating, server-side pre-roll ad caching, ADTS + PCM envelope fingerprinting, local JSON output, and optional Cloudflare R2 upload. |
| `publisher/yamnet/` | Optional local YAMNet ONNX audio gate (`onnxruntime-node`, SHA-256 verified `yamnet.onnx`) and pure-Rust Symphonia ADTS AAC decoder (`clois-aac-dec`). |
| `server.mjs` / `ad-cache.mjs` | Zero-dependency `node:http` server for subtitle/presence hosting, pre-roll ad cache, word translation, ABAIR quota status, daily Gemini budget enforcement, and optional local Web Live DVR. |
| `public/index.html` | Single-file local/dev web client (HTML, CSS, JS) with live radio player, live transcript feed, Word Inspector, TV Strip mode, and settings modal. |
| `cloudflare-worker/` | Optional Cloudflare Worker (`presence-worker.js` + `wrangler.toml.example`) for remote listener heartbeats so a self-hosted publisher sleeps at 0 API tokens when idle. |
| `Dockerfile` / `fly.toml` | Single-container Fly.io deployment (`node:22-bookworm-slim`, London `lhr`, persistent `/data` volume, auto-stop/start on HTTP). |
| `Caddyfile.example` | Example Caddy reverse-proxy config with automatic HTTPS, stripped spoofable IP headers, and unbuffered MP3/SSE streaming. |

## Prerequisites

- **Node.js 20.6+** (uses built-in `--env-file` and `fetch`)
- **Backend API Keys** (stored in `.env`, never committed):
  - `ABAIR_KEY` — Irish speech recognition key from [ABAIR (abair.ie)](https://abair.ie)
  - `GEMINI_API_KEY` — Google AI Studio key for music gating, English translation, phrase notes, and contextual word lookup
- **Android Build Toolchain** (for the Android app):
  - **Android Studio** (recommended) or **JDK 17 / JDK 21** + **Android SDK 35** + **Gradle 8.10.2** (note: Gradle 8.10.2 does not support JDK 25)

## Quick Start

### 1. Configure Backend Environment

Copy `.env.example` to `.env` and add your keys:

```bash
cp .env.example .env
```

```env
ABAIR_KEY=your_abair_api_key
GEMINI_API_KEY=your_gemini_api_key
# Optional: protect private endpoints with a shared header secret (blocks browser web UI)
# APP_SECRET=your_random_secret
```

Never commit `.env`.

### 2. Start the Backend Server & HLS Publisher

Terminal 1 — presence API, quota status, local subtitle feed, and local dev web UI (`http://localhost:3456`):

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
     # Public Android backend (no APP_SECRET; relies on ENABLE_LIVE_DVR=false, rate limits, and daily caps):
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
- **Public Web Server**: See [`Caddyfile.example`](Caddyfile.example) for automatic HTTPS with stripped proxy headers and `flush_interval -1`, and set `NODE_ENV=production`, `TRUST_PROXY=true`, and `ADMIN_KEY` in `.env`.

## Attribution, Non-Affiliation & Broadcast Content Notice

Clois Gaeilge, Feic Gaeilge is an independent open-source project and is **not affiliated with, endorsed by, or sponsored by RTÉ, ABAIR / Trinity College Dublin, Foras na Gaeilge, or Google**.

- **RTÉ Raidió na Gaeltachta**: Live radio broadcasts belong to **Raidió Teilifís Éireann (RTÉ)**. In Android Direct HLS mode, audio streams directly from RTÉ to the listener's device in volatile RAM and is never saved to disk, uploaded, or redistributed. The optional local Web Live DVR mode (`/api/live/stream.mp3`, disabled by default in production via `ENABLE_LIVE_DVR=false`) proxies RTÉ MP3 audio and is intended strictly for personal/development use unless authorized by RTÉ.
- **ABAIR (Trinity College Dublin)**: Irish automatic speech recognition is powered by [ABAIR](https://abair.ie), Phonetics and Speech Laboratory, Trinity College Dublin. Please review ABAIR's API terms of use and quota limits before running a public deployment.
- **Foras na Gaeilge**: Dictionary buttons deep-link to public web pages on [Teanglann.ie](https://www.teanglann.ie) and [Foclóir.ie](https://www.focloir.ie) in the user's browser.
- **Google**: Translation, phrase notes, contextual word definitions, and fallback music gating use the Google Gemini API; the optional local web UI loads fonts from Google Fonts.
- See [PRIVACY.md](PRIVACY.md), [SECURITY.md](SECURITY.md), and [NOTICE](NOTICE) for privacy, security, and third-party license details.

## License

Copyright 2026 Clois Gaeilge Contributors. Licensed under the [Apache License, Version 2.0](LICENSE) (code and original assets only; see [NOTICE](NOTICE)).
