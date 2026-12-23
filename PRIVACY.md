# Privacy Policy — Clois Gaeilge, Feic Gaeilge

**Effective Date:** December 2026

Clois Gaeilge, Feic Gaeilge ("the App") is an open-source Irish radio subtitle client and self-hostable backend (`https://github.com/pjm4/irish-radio-subtitles`). We do not require user accounts, do not sell personal data, do not display third-party ads, and do not run behavioral analytics.

## 1. Data Processed by the Android App

- **Live Audio Streaming (Volatile RAM Only):** The App streams live radio directly from RTÉ Raidió na Gaeltachta (`rte.ie` / Triton Digital CDN) into volatile device RAM (~3 MB rolling buffer). Audio is never written to device storage, is cleared when playback stops, and **zero audio is ever uploaded from your device**. No microphone permission is requested (`RECORD_AUDIO` is never declared). Your device IP address is visible to the broadcaster's CDN to deliver the audio stream.
- **Configured Subtitle Server Requests:** When you connect to a subtitle server (hosted or self-hosted), the App sends:
  - An **ephemeral random UUID (`clientId`)** generated fresh on each app launch (never persisted or linked to your device ID or account) for listener presence heartbeats (`POST /api/hls/presence/ping`), so the server sleeps when no one is listening.
  - Read-only requests for the text-only live subtitle feed (`GET /data/live_hls_subtitles.json`) and daily speech-recognition quota telemetry (`GET /api/abair/status`).
  - Read-only broadcast ad metadata (`POST /api/ads/lookup`, containing only Triton ad ID/duration hints) to match server-cached subtitles for repeated Irish pre-roll radio ads. No audio leaves the device.
  - **Tapped Irish words and their surrounding broadcast sentence** (`POST /api/translate-word`) when you use the Word Inspector.
- **External Dictionary Links:** Tapping **Teanglann**, **Foclóir**, or **Grammar** opens the public website (`teanglann.ie` or `focloir.ie`, operated by Foras na Gaeilge) in your device's web browser.
- **Local Preferences:** Display settings (theme, English display mode, word highlighting, waveform animation) are stored locally in Android `SharedPreferences`. Cloud backup and Android device-to-device data extraction are explicitly disabled (`allowBackup="false"`).

## 2. Data Processed by the Backend (`server.mjs` & `publisher/`)

- **IP Addresses:** Processed transiently in memory for per-IP rate limiting and active viewer capacity counting. IP addresses are not written to persistent databases.
- **Third-Party APIs:** The backend sends public broadcast radio audio segments fetched directly from RTÉ to **ABAIR (Trinity College Dublin)** for Irish automatic speech recognition, and sends broadcast text, borderline audio segments, and tapped Word Inspector lookups to the **Google Gemini API** for music detection, English translation, phrase notes, and word definitions.
- **Non-Personal Server Caches:** To minimize API usage and enforce daily safety ceilings, the backend stores three bounded, non-personal JSON files on disk (`/data/` in Docker/Fly.io or `public/data/` locally):
  - `word_translations_cache.json` — cached Irish word definitions keyed by normalized word and broadcast sentence hash (no user IDs or IP addresses).
  - `ad_subtitles_cache.json` — cached subtitles for repeated public RTÉ pre-roll ads transcribed server-side by the publisher (no user data).
  - `gemini_usage.json` — aggregate daily call and token counters used to enforce hard daily budget caps (no per-user tracking).
- **Optional Cloudflare R2 / Workers Presence:** If a self-hosting operator enables Cloudflare R2 and `cloudflare-worker/presence-worker.js`, R2 stores only the text-only broadcast subtitle feed, and Workers KV stores only the UTC timestamp of the most recent anonymous listener heartbeat (`last_ping_ms`, with no IP addresses or client IDs persisted).
- **Optional Web Interface (Local / Development Only):** Disabled in production by default (`ENABLE_LIVE_DVR=false`). When enabled locally, the web interface loads fonts from Google Fonts (`fonts.googleapis.com` / `fonts.gstatic.com`), which receives standard HTTP request metadata (IP address and user agent), and stores display preferences in browser `localStorage`.

## 3. Data Retention & Deletion

- Ephemeral presence IDs expire automatically from server memory within 10 minutes of disconnect.
- Server-side broadcast/word caches contain no personal data and are bounded in size.
- Local Android app preferences can be cleared at any time via **Android Settings > Apps > Clois Gaeilge > Storage > Clear Data**, or by uninstalling the App. Web preferences can be cleared via your browser's site data settings.

## 4. Children's Privacy

The App does not knowingly collect personal information from children or any other users.

## 5. Contact

For privacy questions regarding the open-source project, open an issue on the project repository at [github.com/pjm4/irish-radio-subtitles](https://github.com/pjm4/irish-radio-subtitles/issues). If you connect to a third-party self-hosted deployment, contact that deployment's operator directly.
