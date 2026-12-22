# Privacy Policy — Clois Gaeilge, Feic Gaeilge

**Effective Date:** December 2026

Clois Gaeilge, Feic Gaeilge ("the App") is an open-source Irish radio subtitle client and self-hostable backend. We do not require user accounts, do not sell data, do not display third-party ads, and do not run behavioral analytics.

## 1. Data Processed by the Android App

- **Live Audio Streaming (Volatile RAM Only):** The App streams live radio directly from RTÉ Raidió na Gaeltachta (`rte.ie` / Triton Digital CDN) into volatile device RAM (~3 MB rolling buffer). Audio is never written to device storage and is cleared when playback stops. Your device IP address is visible to the broadcaster's CDN to deliver the stream.
- **Configured Subtitle Server Requests:** When you connect to a subtitle server (self-hosted or operator-hosted), the App sends:
  - An **ephemeral random UUID (`clientId`)** generated fresh on each app launch (never persisted or linked to your device ID or account) for listener presence heartbeats (`POST /api/hls/presence/ping`), so the server sleeps when no one is listening.
  - **Tapped Irish words and their surrounding broadcast sentence** (`POST /api/translate-word`) when you use the Word Inspector.
  - **Pre-roll radio advertisement audio segments** (`POST /api/ads/submit`) when an uncached radio pre-roll ad is encountered on an authenticated server, solely to generate and cache broadcast ad subtitles. No microphone audio is ever accessed or recorded (`RECORD_AUDIO` is never requested).
- **External Dictionary Links:** Tapping **Teanglann**, **Foclóir**, or **Grammar** opens the public website (`teanglann.ie` or `focloir.ie`) in your device's web browser.
- **Local Preferences:** Display settings (theme, English display mode, word highlighting, waveform animation) are stored locally in Android `SharedPreferences`. Cloud backup and Android device-to-device data extraction are explicitly disabled (`allowBackup="false"`).

## 2. Data Processed by the Self-Hosted Backend (`server.mjs` & `publisher/`)

- **IP Addresses:** Processed transiently in memory for per-IP rate limiting and active viewer capacity counting. IP addresses are not written to persistent databases.
- **Third-Party APIs:** The backend sends public radio audio segments to **ABAIR (Trinity College Dublin)** for Irish speech recognition and text/audio snippets to the **Google Gemini API** for music detection, translation, and word definitions.
- **Web Interface:** The optional web interface loads fonts from Google Fonts (`fonts.googleapis.com` / `fonts.gstatic.com`), which receives standard HTTP request metadata (IP address and user agent).

## 3. Data Retention & Deletion

- Ephemeral presence IDs expire automatically from server memory within 10 minutes of disconnect.
- Local Android app preferences can be cleared at any time via Android Settings > Apps > Clois Gaeilge > Storage > Clear Data, or by uninstalling the App.

## 4. Children's Privacy

The App does not knowingly collect personal information from children or any other users.

## 5. Contact

For privacy questions regarding the open-source project, open an issue on the project's GitHub repository. If you use a third-party hosted deployment, contact that deployment's operator directly.
