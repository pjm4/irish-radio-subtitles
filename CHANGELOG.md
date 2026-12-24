# Changelog

All notable changes to **Clois Gaeilge, Feic Gaeilge** will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [0.1.0] - 2026-12-24

### Added
- Native Android client (`android/`, AGP `9.5.3`, Gradle `9.9.4`, Kotlin `2.5.0`, Jetpack Compose, Media3 `1.11.2`) streaming RTÉ Raidió na Gaeltachta directly into volatile RAM (`memhls://`) with `±23ms` ADTS fingerprint and 50 ms PCM envelope subtitle sync, foreground `MediaSession` playback service, toggleable English display (**Show / Blur / Hide**), multi-speaker dialogue turn cards, phrase notes, and Word Inspector.
- Intra-card word-level alignment (`publisher/word-align.mjs`) combining ABAIR `/v4/subtitles` timed utterances, 25 ms vocal-band energy envelopes, and Irish syllable weighting.
- Zero-dependency Node.js API server (`server.mjs`) and HLS subtitle publisher (`publisher/hls-publisher.mjs`) with listener presence gating, server-side Irish pre-roll ad caching (`ad-cache.mjs`), ABAIR v4 Irish ASR, Gemini translation/word lookup, and persistent daily Gemini budget ceilings.
- Optional local YAMNet ONNX audio gate (`publisher/yamnet/`) and pure-Rust Symphonia `0.6.1` ADTS AAC decoder (`clois-aac-dec`) cutting Gemini gate calls by ~90–95%.
- Single-container Fly.io deployment (`Dockerfile` on `node:26-bookworm-slim`, `fly.toml`, `docker-entrypoint.sh`) with scale-to-zero auto-stop/start and persistent `/data` volume initialization, plus optional Cloudflare R2 and Worker presence support (`cloudflare-worker/`).
- Full third-party license notices (`LICENSE`, `NOTICE`, `LICENSES/OFL-1.1.txt`, `LICENSES/MPL-2.0.txt`, and in-app `third_party_notices.txt`) and privacy/security documentation (`PRIVACY.md`, `SECURITY.md`).
