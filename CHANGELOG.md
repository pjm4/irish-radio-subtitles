# Changelog

All notable changes to **Clois Gaeilge, Feic Gaeilge** will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [0.1.5] - 2026-12-29

### Added
- **Landscape Subtitle Mode**: Full-viewport landscape playback with a collapsible side-by-side English translation and idiom panel, compact single-row transport bar, vertically centered music break cards, and an animated first-time landscape rotation hint.
- **Full Irish (`Gaeilge`) App UI**: Persistent **English / Gaeilge** app language selector in Settings with full Irish localization across screens, sheets, Word Inspector grammatical labels and `/ga/` dictionary links, and foreground media notifications (with AAB language splitting disabled so Irish resources are always bundled).
- **Live Wake & Resume Status Banner**: Persistent status banner during backend wake-up and playback resume that remains visible until live subtitles return.
- **Standalone Raspberry Pi Pre-Roll Ad Seeder** (`publisher/pi-ad-seeder.py`): Captures complete RTÉ Raidió na Gaeltachta pre-roll ads from segment `#0`, matches cached entries via 64-bit FNV-1a ADTS fingerprints with offset-guided probing, reuses persistent HTTP/HTTPS connections, refreshes cached entries every 24 hours, and submits unseen ads via `/api/ads/submit`.
- **Android Preference Auto Backup**: Scoped Android Auto Backup and device-to-device transfer for `clois_feic_gaeilge_prefs.xml` so display preferences persist across reinstalls and upgrades.
- **Automated Tag-Triggered GitHub Releases** (`.github/workflows/release.yml`): Publishes GitHub Releases automatically from `CHANGELOG.md` whenever a `v*` tag is pushed.

### Changed
- **App Identity & Package Namespace**: Renamed the short app name to **Clois Feic Gaeilge**, updated the Android application ID and Kotlin package namespace to `eu.cloisfeicgaeilge`, and aligned Fly.io, CI, Cloudflare Worker, and documentation slugs.
- **Privacy Policy & Web Site** (`cloudflare-worker/site-worker.js`): Made `site-worker.js` the single source of truth for the live privacy policy with edge-cached repo icons, a 3-way Light/System/Dark theme switcher, and separate **Open Source Licenses** and **Privacy Policy** rows in Android Settings.
- **Settings Badge & Build Info**: Scoped the Settings indicator badge strictly to ABAIR daily quota alerts (terracotta below 15%, red when exhausted) and formatted release `APP_BUILD` as `<versionCode> (<versionName>) · <short-sha>` to match Play Console labels.
- **Android Permissions & Build Performance**: Removed the unnecessary `POST_NOTIFICATIONS` permission and runtime prompt, raised Gradle JVM heap to `3072m`, and enabled Gradle build caching and parallel execution.
- **README Screenshot Gallery**: Expanded and normalized the README screenshot gallery to an 8-screen (`4×2`) light/dark showcase.

### Fixed
- **Live Audio Repeat Guard**: Removed automatic backward live playback seeks when initial or lagging subtitle cards arrive so live audio never repeats.
- **Active Sentence Auto-Scroll**: Smoothly keeps the highlighted sentence inside tall cards (including multi-speaker turns in landscape) above the transport dock without fighting manual drags, and clamps the last card below the station pill.
- **Cached Ad Speech Spans**: Added an Irish word-weight minimum-duration guardrail for cached pre-roll ad cues so Gemini does not cut off `speechEndSec` at mid-ad pauses.
- **Idle Screen ASR Tooltip & MediaSession Teardown**: Fixed right-edge tooltip clipping with snappy fade transitions, and set `STATE_STOPPED` with a vector stop icon during `MediaSession` teardown.

## [0.1.0] - 2026-12-24

### Added
- Native Android client (`android/`, AGP `9.5.3`, Gradle `9.9.4`, Kotlin `2.5.0`, Jetpack Compose, Media3 `1.11.2`) streaming RTÉ Raidió na Gaeltachta directly into volatile RAM (`memhls://`) with `±23ms` ADTS fingerprint and 50 ms PCM envelope subtitle sync, foreground `MediaSession` playback service, toggleable English display (**Show / Blur / Hide**), multi-speaker dialogue turn cards, phrase notes, and Word Inspector.
- Intra-card word-level alignment (`publisher/word-align.mjs`) combining ABAIR `/v4/subtitles` timed utterances, 25 ms vocal-band energy envelopes, and Irish syllable weighting.
- Zero-dependency Node.js API server (`server.mjs`) and HLS subtitle publisher (`publisher/hls-publisher.mjs`) with listener presence gating, server-side Irish pre-roll ad caching (`ad-cache.mjs`), ABAIR v4 Irish ASR, Gemini translation/word lookup, and persistent daily Gemini budget ceilings.
- Optional local YAMNet ONNX audio gate (`publisher/yamnet/`) and pure-Rust Symphonia `0.6.1` ADTS AAC decoder (`clois-aac-dec`) cutting Gemini gate calls by ~90–95%.
- Single-container Fly.io deployment (`Dockerfile` on `node:26-bookworm-slim`, `fly.toml`, `docker-entrypoint.sh`) with scale-to-zero auto-stop/start and persistent `/data` volume initialization, plus optional Cloudflare R2 and Worker presence support (`cloudflare-worker/`).
- Full third-party license notices (`LICENSE`, `NOTICE`, `LICENSES/OFL-1.1.txt`, `LICENSES/MPL-2.0.txt`, and in-app `third_party_notices.txt`) and privacy/security documentation (`PRIVACY.md`, `SECURITY.md`).

[Unreleased]: https://github.com/pjm4/irish-radio-subtitles/compare/v0.1.5...HEAD
[0.1.5]: https://github.com/pjm4/irish-radio-subtitles/compare/v0.1.0...v0.1.5
[0.1.0]: https://github.com/pjm4/irish-radio-subtitles/releases/tag/v0.1.0
