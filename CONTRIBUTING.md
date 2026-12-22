# Contributing to Clois Gaeilge, Feic Gaeilge

Thank you for helping improve live Irish-language radio subtitles!

## Development Setup

### Backend & Web (`server.mjs`, `publisher/`, `public/index.html`)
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
- Requires **JDK 17 or JDK 21** (Gradle 8.10.2 does not support JDK 25) and **Android SDK 35**.
- Copy relevant values from `android/local.properties.example` to `android/local.properties`.
- Use the included Gradle wrapper:
  ```bash
  cd android
  ./gradlew :app:assembleDebug
  ```

## Checks Before Opening a Pull Request

1. **Node syntax & backend tests:**
   ```bash
   node --check server.mjs
   node --check ad-cache.mjs
   node --check publisher/hls-publisher.mjs
   node --test tests/*.test.mjs
   ```
2. **Inline web JS syntax check:**
   ```bash
   node -e "const fs=require('fs');const m=fs.readFileSync('public/index.html','utf8').match(/<script>([\s\S]*?)<\/script>/);new Function(m[1]);"
   ```
3. **Android unit tests & build:**
   ```bash
   cd android
   ./gradlew :app:testDebugUnitTest :app:assembleDebug
   ```
4. **Never commit secrets or local artifacts** (`.env`, `android/local.properties`, keystores, `.mp3`/`.aac` recordings, or generated `public/data/live_hls_subtitles.json`).

## Licensing

By submitting a pull request, you agree that your contributions are licensed under the [Apache License, Version 2.0](LICENSE).
