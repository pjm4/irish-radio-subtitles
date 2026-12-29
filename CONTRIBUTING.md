# Contributing to Clois Gaeilge, Feic Gaeilge

Thank you for helping improve live Irish-language radio subtitles!

## Development Setup

### Backend (`server.mjs`, `ad-cache.mjs`, `publisher/`)
- Requires **Node.js 20.6+** (zero npm dependencies for core server and publisher).
- Copy `.env.example` to `.env` and add your `ABAIR_KEY` and `GEMINI_API_KEY`.
- Start the server and publisher:
  ```bash
  node --env-file=.env server.mjs
  node --env-file=.env publisher/hls-publisher.mjs
  ```
- Optional local YAMNet audio gate:
  ```bash
  npm ci --prefix publisher/yamnet --omit=dev
  node publisher/yamnet/download-model.mjs
  ```

### Android Client (`android/`)
- Requires **JDK 17 or JDK 21** and **Android SDK 37.1** (Gradle 9.9.4 wrapper included).
- Copy relevant values from `android/local.properties.example` to `android/local.properties`.
- Use the included Gradle wrapper:
  ```bash
  cd android
  ./gradlew :app:assembleDebug
  ```

## Checks Before Opening a Pull Request

1. **Node & Worker syntax checks and backend tests:**
   ```bash
   node --check lib/atomic-fs.mjs
   node --check lib/build-info.mjs
   node --check server.mjs
   node --check ad-cache.mjs
   node --check publisher/hls-publisher.mjs
   node --check publisher/word-align.mjs
   node --check publisher/yamnet/yamnet-gate.mjs
   node --check publisher/yamnet/download-model.mjs
   node --check publisher/yamnet/shadow-bench.mjs
   node --check android/scripts/play-release.mjs
   node --check cloudflare-worker/presence-worker.js
   node --check cloudflare-worker/site-worker.js
   node --check tests/security.test.mjs
   node --check tests/unit.test.mjs
   node --test tests/*.test.mjs
   ```
2. **Android unit tests, lint & build:**
   ```bash
   cd android
   ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
   ```
3. **Never commit secrets or local artifacts** (`.env`, `android/local.properties`, keystores, `.mp3`/`.aac` recordings, or generated `public/data/live_hls_subtitles.json`).

## Licensing

By submitting a pull request, you agree that your contributions are licensed under the [Apache License, Version 2.0](LICENSE).
